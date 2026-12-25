#include "headset.h"
#include <QDBusInterface>
#include <QDBusMessage>
#include <QDBusMetaType>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QElapsedTimer>
#include <QSocketNotifier>
#include <QThread>
#include <cerrno>
#include <fcntl.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>

using Interfaces = QMap<QString, QVariantMap>;
using Objects = QMap<QDBusObjectPath, Interfaces>;
Q_DECLARE_METATYPE(Interfaces)
Q_DECLARE_METATYPE(Objects)

static const QString Bluez = "org.bluez";
static const QString ProfilePath = "/dev/peatsfast/serial";
static constexpr int LingerMs = 20000;

// From <bluetooth/rfcomm.h>, to do without the BlueZ headers.
struct RfcommAddress {
    sa_family_t family;
    quint8 address[6];
    quint8 channel;
};
static constexpr int ProtocolRfcomm = 3;

Headset::Headset(QObject *parent)
    : QObject(parent), m_bus(QDBusConnection::systemBus()), m_settings("peats-fast", "peats-fast")
{
    qDBusRegisterMetaType<Interfaces>();
    qDBusRegisterMetaType<Objects>();

    State s;
    for (const PropInfo &i : Protocol::props)
        if (m_settings.contains(i.key)) s.values[i.prop] = m_settings.value(i.key).toInt();
    if (m_settings.contains("battery")) s.battery = m_settings.value("battery").toInt();
    m_eq = m_settings.value("eq").toString();
    const QStringList gains = m_settings.value("sliders").toStringList();
    if (gains.size() == qsizetype(m_userDb.size()))
        for (size_t i = 0; i < m_userDb.size(); i++) m_userDb[i] = gains[qsizetype(i)].toDouble();

    auto time = std::make_shared<QElapsedTimer>();
    time->start();
    m_session = std::make_unique<Session>(
        Clock{[time] { return time->elapsed(); },
              [this](int ms, std::function<void()> f) { QTimer::singleShot(ms, Qt::PreciseTimer, this, std::move(f)); }},
        s, [this] { emit changed(); });

    m_refresh.setSingleShot(true);
    m_refresh.setInterval(100);
    connect(&m_refresh, &QTimer::timeout, this, &Headset::refresh);
    m_linger.setSingleShot(true);
    m_linger.setInterval(LingerMs);
    connect(&m_linger, &QTimer::timeout, this, [this] { if (m_holders.isEmpty()) close(); });
    m_poll.setInterval(5000);
    connect(&m_poll, &QTimer::timeout, this, [this] { m_session->poll(++m_polls % 12 == 0); });

    const QString manager = "org.freedesktop.DBus.ObjectManager";
    m_bus.connect(Bluez, "/", manager, "InterfacesAdded", this, SLOT(onObjects()));
    m_bus.connect(Bluez, "/", manager, "InterfacesRemoved", this, SLOT(onObjects()));
    m_bus.connect(Bluez, QString(), "org.freedesktop.DBus.Properties", "PropertiesChanged", this,
                  SLOT(onProperties(QString, QVariantMap, QStringList)));
    // Queued: with no system bus at all this settles at once, before anyone is listening.
    QTimer::singleShot(0, this, &Headset::refresh);
}

Headset::~Headset()
{
    m_attempt++;
    if (m_sweeper) m_sweeper->wait();
    save();
    m_refresh.stop();
    blockSignals(true);
    if (m_fd >= 0) { ::shutdown(m_fd, SHUT_RDWR); ::close(m_fd); }
}

// ---- What the window, the tray and the command line use.

void Headset::hold(const QString &who)
{
    m_holders.insert(who);
    m_linger.stop();
    m_failures = 0;
    refresh();
}

void Headset::release(const QString &who)
{
    m_holders.remove(who);
    if (m_holders.isEmpty()) m_linger.start();
    save();
}

void Headset::connectDevice()
{
    if (m_device.isEmpty()) return;
    become(Link::Connecting);
    auto call = QDBusMessage::createMethodCall(Bluez, m_device, "org.bluez.Device1", "Connect");
    auto *w = new QDBusPendingCallWatcher(m_bus.asyncCall(call, 30000), this);
    connect(w, &QDBusPendingCallWatcher::finished, this, [this, w] { w->deleteLater(); refresh(); });
}

void Headset::preset(const QString &name)
{
    if (name == SpacePro::Custom) return custom(m_userDb);
    for (const auto &p : SpacePro::presets()) {
        if (p.name != name) continue;
        m_eq = name;
        m_session->applyEq(p.curve);
        emit changed();
        save();
    }
}

void Headset::custom(const Gains &db)
{
    m_userDb = db;
    m_eq = SpacePro::Custom;
    m_session->applyEq(SpacePro::custom(db));
    emit changed();
}

// ---- Finding the headphones.

void Headset::onProperties(const QString &interface, const QVariantMap &changed, const QStringList &)
{
    static const QStringList matter{"Connected", "Paired", "Powered", "Alias", "Name"};
    if (interface != "org.bluez.Device1" && interface != "org.bluez.Adapter1") return;
    for (const QString &k : matter)
        if (changed.contains(k)) return m_refresh.start();
}

void Headset::refresh()
{
    auto call = QDBusMessage::createMethodCall(Bluez, "/", "org.freedesktop.DBus.ObjectManager", "GetManagedObjects");
    auto *w = new QDBusPendingCallWatcher(m_bus.asyncCall(call, 5000), this);
    connect(w, &QDBusPendingCallWatcher::finished, this, [this, w] {
        w->deleteLater();
        const QDBusPendingReply<Objects> reply = *w;
        const QString chosen = m_settings.value("address").toString();
        bool adapter = false, powered = false;
        m_device.clear();
        m_deviceConnected = false;
        if (!reply.isError()) {
            const Objects objects = reply.value();
            for (auto it = objects.begin(); it != objects.end(); ++it) {
                if (it->contains("org.bluez.Adapter1")) {
                    adapter = true;
                    powered |= it->value("org.bluez.Adapter1").value("Powered").toBool();
                }
                const QVariantMap d = it->value("org.bluez.Device1");
                if (!d.value("Paired").toBool()) continue;
                const bool match = chosen.isEmpty()
                    ? d.value("Name").toString().contains("space pro", Qt::CaseInsensitive)
                    : d.value("Address").toString().compare(chosen, Qt::CaseInsensitive) == 0;
                // Two adapters may both know the headphones: the connected one wins.
                if (!match || (m_deviceConnected && !d.value("Connected").toBool())) continue;
                m_device = it.key().path();
                m_deviceConnected = d.value("Connected").toBool();
            }
        }
        if (!adapter) { close(); return become(Link::NoBluetooth); }
        if (!powered) { close(); return become(Link::BluetoothOff); }
        if (m_device.isEmpty()) { close(); return become(Link::NotPaired); }
        // Left alone when they are connected elsewhere: opening a window must not take them from the phone.
        if (!m_deviceConnected) { close(); return become(Link::Away); }
        if (m_fd >= 0) return become(Link::Connected);
        if (!m_opening) { if (m_holders.isEmpty()) become(Link::Connecting); else open(); }
    });
}

// ---- The control channel.

void Headset::open()
{
    const quint64 mine = ++m_attempt;
    m_opening = true;
    become(Link::Connecting);

    if (!m_profile) {
        auto *profile = new SerialProfile(this);
        m_bus.registerObject(ProfilePath, profile, QDBusConnection::ExportAllSlots);
        auto call = QDBusMessage::createMethodCall(Bluez, "/org/bluez", "org.bluez.ProfileManager1", "RegisterProfile");
        call << QVariant::fromValue(QDBusObjectPath(ProfilePath)) << QString(Protocol::SppUuid)
             << QVariantMap{{"Name", "Peats Fast"}, {"Role", "client"}, {"AutoConnect", false}};
        const auto reply = m_bus.call(call, QDBus::Block, 3000);
        m_profile = reply.type() != QDBusMessage::ErrorMessage;
        if (!m_profile) {
            qInfo("BlueZ would not register the serial profile: %s", qPrintable(reply.errorMessage()));
            m_bus.unregisterObject(ProfilePath);
            delete profile;
            return sweep(mine);
        }
    }
    auto call = QDBusMessage::createMethodCall(Bluez, m_device, "org.bluez.Device1", "ConnectProfile");
    call << QString(Protocol::SppUuid);
    auto *w = new QDBusPendingCallWatcher(m_bus.asyncCall(call, 20000), this);
    connect(w, &QDBusPendingCallWatcher::finished, this, [this, w, mine] {
        w->deleteLater();
        if (mine != m_attempt || m_fd >= 0) return;
        const QDBusPendingReply<> reply = *w;
        if (reply.isError()) {
            qInfo("BlueZ could not open the serial service: %s", qPrintable(reply.error().message()));
            return sweep(mine);
        }
        // The channel normally arrives before this reply.
        QTimer::singleShot(1000, this, [this, mine] { if (mine == m_attempt && m_fd < 0) sweep(mine); });
    });
}

/// Opens one channel and checks that the headphones' protocol answers there. Returns a socket, or -errno.
static int tryChannel(const RfcommAddress &to, const std::function<bool()> &cancelled)
{
    const int fd = ::socket(AF_BLUETOOTH, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, ProtocolRfcomm);
    if (fd < 0) return -errno;
    const auto fail = [fd](int e) { ::close(fd); return -e; };
    if (::connect(fd, reinterpret_cast<const sockaddr *>(&to), sizeof to) < 0) {
        if (errno != EINPROGRESS && errno != EAGAIN) return fail(errno);
        pollfd p{fd, POLLOUT, 0};
        if (::poll(&p, 1, 5000) <= 0) return fail(ETIMEDOUT);
        int e = 0;
        socklen_t n = sizeof e;
        ::getsockopt(fd, SOL_SOCKET, SO_ERROR, &e, &n);
        if (e) return fail(e);
    }
    const QByteArray ask = Protocol::encode(Protocol::GetFirmware);
    FrameParser parser;
    for (int i = 0; i < 4 && !cancelled(); i++) { // Deaf for the first ~600 ms, so ask more than once.
        if (::send(fd, ask.constData(), size_t(ask.size()), MSG_NOSIGNAL) < 0) return fail(errno);
        pollfd p{fd, POLLIN, 0};
        if (::poll(&p, 1, 500) <= 0) continue;
        char buf[512];
        const ssize_t n = ::recv(fd, buf, sizeof buf, 0);
        if (n <= 0) return fail(ECONNRESET);
        for (const Frame &f : parser.feed(QByteArray(buf, n)))
            if (f.vendor == Protocol::Vendor && f.command & 0x8000) return fd;
    }
    return fail(ENOPROTOOPT);
}

/// When BlueZ finds no serial service: try the channels one by one, as some firmware leaves it out of its records.
void Headset::sweep(quint64 mine)
{
    if (mine != m_attempt) return;
    if (m_sweeper) return retry();
    RfcommAddress to{AF_BLUETOOTH, {}, 0};
    // ".../dev_AA_BB_CC_DD_EE_FF", stored last byte first.
    const QStringList parts = m_device.section("dev_", -1).split('_');
    if (parts.size() != 6) return retry();
    for (int i = 0; i < 6; i++) to.address[5 - i] = quint8(parts[i].toUInt(nullptr, 16));

    QList<int> channels;
    if (const int known = m_settings.value("channel").toInt()) channels << known;
    for (int c = 1; c <= 30; c++) if (!channels.contains(c)) channels << c;

    m_sweeper = QThread::create([this, to, channels, mine]() mutable {
        const auto cancelled = [&] { return mine != m_attempt; };
        int found = -1, channel = 0;
        for (int c : channels) {
            if (cancelled()) break;
            to.channel = quint8(c);
            const int r = tryChannel(to, cancelled);
            if (r >= 0) { found = r; channel = c; break; }
            // The headphones themselves are out of reach, or this system has no Bluetooth sockets.
            if (r == -EHOSTDOWN || r == -EHOSTUNREACH || r == -EAFNOSUPPORT || r == -EPROTONOSUPPORT || r == -EPERM || r == -EACCES) break;
        }
        QMetaObject::invokeMethod(this, [this, found, channel, mine] {
            if (mine != m_attempt) { if (found >= 0) ::close(found); return; }
            if (found < 0) return retry();
            m_settings.setValue("channel", channel);
            adopt(found);
        }, Qt::QueuedConnection);
    });
    connect(m_sweeper, &QThread::finished, this, [this] { m_sweeper->deleteLater(); m_sweeper = nullptr; });
    m_sweeper->start();
}

void SerialProfile::NewConnection(const QDBusObjectPath &device, const QDBusUnixFileDescriptor &fd, const QVariantMap &)
{
    const int own = ::fcntl(fd.fileDescriptor(), F_DUPFD_CLOEXEC, 0);
    if (own < 0) return;
    if (device.path() != m_headset->m_device || m_headset->m_fd >= 0 || !m_headset->m_opening) {
        ::shutdown(own, SHUT_RDWR);
        ::close(own);
        return;
    }
    m_headset->adopt(own);
}

void SerialProfile::RequestDisconnection(const QDBusObjectPath &device)
{
    if (device.path() == m_headset->m_device && m_headset->m_fd >= 0) m_headset->lost();
}

void Headset::adopt(int fd)
{
    m_opening = false;
    m_failures = 0;
    m_fd = fd;
    ::fcntl(fd, F_SETFL, ::fcntl(fd, F_GETFL) | O_NONBLOCK);
    m_notifier = new QSocketNotifier(fd, QSocketNotifier::Read, this);
    connect(m_notifier, &QSocketNotifier::activated, this, [this] {
        char buf[1024];
        const ssize_t n = ::read(m_fd, buf, sizeof buf);
        if (n > 0) return m_session->received(QByteArray(buf, n));
        if (n < 0 && (errno == EAGAIN || errno == EINTR)) return;
        lost();
    });
    m_session->attach([this](const QByteArray &frame) {
        if (m_fd < 0) return;
        if (::write(m_fd, frame.constData(), size_t(frame.size())) == frame.size()) return;
        // Not from inside the session's own write.
        QTimer::singleShot(0, this, [this, mine = m_attempt.load()] { if (mine == m_attempt && m_fd >= 0) lost(); });
    });
    m_poll.start();
    become(Link::Connected);
}

/// Closed by the other side. Changing multipoint does that, so one quick retry is not yet worth an alarm.
void Headset::lost()
{
    close();
    retry();
}

void Headset::close()
{
    m_attempt++;
    m_opening = false;
    m_poll.stop();
    if (m_notifier) {
        m_notifier->setEnabled(false);
        m_notifier->deleteLater();
        m_notifier = nullptr;
    }
    if (m_fd < 0) return;
    ::shutdown(m_fd, SHUT_RDWR); // BlueZ holds a copy, so closing ours would not be enough.
    ::close(m_fd);
    m_fd = -1;
    m_session->detach();
    if (m_link == Link::Connected) become(Link::Connecting);
    save();
}

void Headset::retry()
{
    const quint64 mine = ++m_attempt;
    m_opening = false;
    if (m_holders.isEmpty()) return;
    become(m_failures == 0 ? Link::Connecting : Link::Failed);
    static constexpr int waits[] = {800, 2000, 4000, 8000};
    QTimer::singleShot(waits[std::min(m_failures, 3)], this, [this, mine] { if (mine == m_attempt) refresh(); });
    m_failures++;
}

void Headset::become(Link l)
{
    if (l == m_link) return;
    m_link = l;
    emit changed();
}

void Headset::save()
{
    const State &s = m_session->state();
    for (const PropInfo &i : Protocol::props)
        if (s.values.contains(i.prop)) m_settings.setValue(i.key, s.values[i.prop]);
    if (s.battery) m_settings.setValue("battery", *s.battery);
    if (!m_eq.isEmpty()) m_settings.setValue("eq", m_eq);
    QStringList gains;
    for (double g : m_userDb) gains << QString::number(g);
    m_settings.setValue("sliders", gains);
}
