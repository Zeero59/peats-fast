#pragma once
#include "session.h"
#include <QDBusConnection>
#include <QDBusObjectPath>
#include <QDBusUnixFileDescriptor>
#include <QObject>
#include <QSettings>
#include <QTimer>
#include <atomic>
#include <memory>

class QSocketNotifier;
class QThread;

enum class Link { NoBluetooth, BluetoothOff, NotPaired, Away, Connecting, Connected, Failed };

/// The headphones as this computer sees them: found through BlueZ, controlled over a serial channel.
///
/// The channel is open while something holds it and a little longer, so that the next change is
/// instant. Then it is freed, because only one app on one device can have it.
class Headset : public QObject {
    Q_OBJECT
public:
    explicit Headset(QObject *parent = nullptr);
    ~Headset() override;

    Link link() const { return m_link; }
    const State &state() const { return m_session->state(); }
    const Session &session() const { return *m_session; }
    QString eq() const { return m_eq; }
    const Gains &userDb() const { return m_userDb; }

    void hold(const QString &who);
    void release(const QString &who);
    void connectDevice(); ///< Asks BlueZ to connect the paired headphones to this computer.

    void set(Prop prop, int value) { m_session->set(prop, value); }
    void preset(const QString &name);
    void custom(const Gains &db);

signals:
    void changed();

private slots:
    void onProperties(const QString &interface, const QVariantMap &changed, const QStringList &invalidated);
    void onObjects() { m_refresh.start(); }

private:
    friend class SerialProfile;
    void refresh();
    void open();
    void sweep(quint64 mine);
    void adopt(int fd);
    void lost();
    void retry();
    void close();
    void become(Link l);
    void save();

    QDBusConnection m_bus;
    QSettings m_settings;
    std::unique_ptr<Session> m_session;
    QTimer m_refresh, m_linger, m_poll;
    QSet<QString> m_holders;
    QString m_device; ///< BlueZ object path.
    bool m_deviceConnected = false;
    Link m_link = Link::Connecting;
    QString m_eq;
    Gains m_userDb{};
    int m_fd = -1;
    QSocketNotifier *m_notifier = nullptr;
    bool m_opening = false, m_profile = false;
    int m_failures = 0, m_polls = 0;
    std::atomic<quint64> m_attempt = 0;
    QThread *m_sweeper = nullptr;
};

/// BlueZ looks up the headphones' serial service and hands the open channel over here.
class SerialProfile : public QObject {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "org.bluez.Profile1")
public:
    explicit SerialProfile(Headset *h) : QObject(h), m_headset(h) {}
public slots:
    void Release() {}
    void NewConnection(const QDBusObjectPath &device, const QDBusUnixFileDescriptor &fd, const QVariantMap &properties);
    void RequestDisconnection(const QDBusObjectPath &device);
private:
    Headset *m_headset;
};
