#include "app.h"

App::App(Headset *headset) : m_headset(headset), m_gains(headset->userDb())
{
    m_send.setSingleShot(true);
    m_send.setInterval(200);
    connect(&m_send, &QTimer::timeout, this, [this] { m_headset->custom(m_gains); });
    connect(m_headset, &Headset::changed, this, [this] {
        if (!m_send.isActive() && m_gains != m_headset->userDb()) { m_gains = m_headset->userDb(); emit gainsChanged(); }
        emit changed();
    });
}

QString App::status() const
{
    if (!usable()) return "Not connected";
    return answered() ? "Connected" : "Connecting…";
}

QString App::notice() const
{
    const State &s = m_headset->state();
    switch (m_headset->link()) {
    case Link::NoBluetooth: return "No Bluetooth adapter found, or the bluetooth service isn't running.";
    case Link::BluetoothOff: return "Bluetooth is off.";
    case Link::NotPaired: return "No paired Space Pro found. Pair it in System Settings › Bluetooth first.";
    case Link::Away: return "The headphones aren't connected to this computer.";
    case Link::Failed: return "Can't control the headphones. Close the SoundPEATS or Peats Fast app on your phone and other computers: only one app can control them at a time.";
    case Link::Connected:
        if (s.silent) return "Connected, but the headphones aren't answering. Try switching them off and on.";
        if (s.wrongModel()) return QString("This isn't a Space Pro (it reports %1), so the equaliser is hidden.").arg(s.firmware);
        break;
    case Link::Connecting: break;
    }
    return {};
}

QVariantMap App::values() const
{
    QVariantMap m;
    for (const PropInfo &i : Protocol::props)
        if (m_headset->state().values.contains(i.prop)) m[i.key] = m_headset->state().values[i.prop];
    return m;
}

void App::set(const QString &name, int value)
{
    for (const PropInfo &i : Protocol::props)
        if (name == i.key) m_headset->set(i.prop, value);
}

QStringList App::presets() const
{
    QStringList names;
    for (const auto &p : SpacePro::presets()) names << p.name;
    return names << SpacePro::Custom;
}

QStringList App::bandNames() const
{
    QStringList names;
    for (const Band &b : SpacePro::presets().first().curve)
        names << (b.hz < 1000 ? QString::number(b.hz) : QString::number(b.hz / 1000.0) + "k");
    return names;
}

QVariantList App::gains() const { return QVariantList(m_gains.begin(), m_gains.end()); }

void App::setGain(int band, double db)
{
    if (band < 0 || band >= int(m_gains.size()) || m_gains[size_t(band)] == db) return;
    m_gains[size_t(band)] = db;
    emit gainsChanged();
    if (!m_send.isActive()) m_send.start();
}

void App::flatten()
{
    m_send.stop();
    m_gains = {};
    emit gainsChanged();
    m_headset->custom(m_gains);
}

void App::setTray(bool on)
{
    if (on == m_tray) return;
    m_tray = on;
    emit trayChanged(on);
}
