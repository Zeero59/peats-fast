#include "session.h"

Session::Session(Clock clock, State initial, std::function<void()> changed)
    : m_clock(std::move(clock)), m_state(std::move(initial)), m_changed(std::move(changed)) {}

void Session::attach(Write write)
{
    m_connection++;
    m_write = std::move(write);
    m_ready = m_firmwareRead = false;
    m_parser.reset();
    State s = m_state;
    s.connected = true;
    s.answered = s.silent = false;
    s.live.clear();
    update(s);
    // Some firmware ignores what arrives in the first ~600 ms. Ask at once anyway, since a quick
    // one then shows its state immediately, and ask again for whatever went missing.
    whileConnected(FirstReadMs, [this] { readMissing(); });
    whileConnected(SettleMs, [this] { becomeReady(); readMissing(); });
    whileConnected(1800, [this] { readMissing(); });
    whileConnected(3500, [this] { readMissing(); });
    whileConnected(SilentMs, [this] {
        if (m_state.answered) return;
        State s = m_state;
        s.silent = true;
        update(s);
    });
}

void Session::detach()
{
    m_connection++;
    m_write = nullptr;
    m_ready = false;
    m_queue.clear();
    m_bandsQueued = 0;
    m_pending.removeIf([](auto it) { return it.value().sent; });
    State s = m_state;
    s.connected = s.answered = s.silent = false;
    s.live.clear();
    update(s);
}

void Session::received(const QByteArray &bytes)
{
    if (!m_write) return;
    for (const Frame &f : m_parser.feed(bytes)) {
        State s = m_state;
        s.answered = true;
        s.silent = false;
        update(s);
        handle(f);
        becomeReady();
    }
}

void Session::set(Prop prop, int value)
{
    std::optional<int> before;
    if (m_state.values.contains(prop)) before = m_state.values[prop];
    if (m_pending.contains(prop) && !m_pending[prop].sent) before = m_pending[prop].before;
    const quint64 id = m_nextId++;
    m_pending[prop] = {value, before, m_clock.now() + WaitMs, id};
    State s = m_state;
    s.values[prop] = value;
    update(s);
    if (m_ready) flush();
    else m_clock.after(WaitMs, [this, prop, id] { if (isPending(prop, id) && !m_pending[prop].sent) lapse(prop); });
}

/// The headphones never came: show what was there before.
void Session::lapse(Prop prop)
{
    const Pending p = m_pending.take(prop);
    State s = m_state;
    if (p.before) s.values[prop] = *p.before;
    else s.values.remove(prop);
    update(s);
}

void Session::applyEq(const Curve &curve)
{
    m_curve = curve;
    m_curveExpires = m_clock.now() + WaitMs;
    if (m_ready) flushEq();
}

void Session::poll(bool withBattery)
{
    if (!m_ready || !m_queue.isEmpty()) return;
    for (const PropInfo &i : Protocol::props)
        if (m_state.live.contains(i.prop) && i.prop != Prop::PromptVolume && i.prop != Prop::Ldac) read(i.get);
    if (withBattery) readBattery();
}

void Session::handle(const Frame &f)
{
    if (f.vendor != Protocol::Vendor) return;
    State s = m_state;
    if (f.command == Protocol::reply(Protocol::GetFirmware)) {
        const QString text = Protocol::text(f.payload);
        if (text.isEmpty()) return;
        m_firmwareRead = true;
        s.firmware = text;
        return update(s);
    }
    // One battery, reported as "left" by most over-ear firmware. 255 means unknown.
    if (f.command == Protocol::reply(Protocol::GetBatteryLeft)) return battery(f, true);
    if (f.command == Protocol::reply(Protocol::GetBatteryRight)) return battery(f, false);

    for (const PropInfo &i : Protocol::props) {
        if (f.command != Protocol::reply(i.get)) continue;
        const auto v = Protocol::value(f.payload);
        if (!v) return;
        s.live.insert(i.prop);
        const auto p = m_pending.constFind(i.prop);
        if (p != m_pending.constEnd()) {
            if (!p->sent || *v != p->value) return update(s); // An old value, on its way before the change.
            m_pending.remove(i.prop);
        }
        s.values[i.prop] = *v;
        return update(s);
    }
}

void Session::battery(const Frame &f, bool left)
{
    const auto v = Protocol::value(f.payload);
    const bool known = v && *v <= 100;
    if (left) m_leftKnown = known;
    if (!known || (!left && m_leftKnown)) return;
    State s = m_state;
    s.battery = v;
    update(s);
}

void Session::becomeReady()
{
    if (m_ready || !m_write) return;
    m_ready = true;
    flush();
    flushEq();
}

void Session::flush()
{
    const auto waiting = m_pending.keys();
    for (Prop prop : waiting) {
        if (!m_pending.contains(prop) || m_pending[prop].sent) continue;
        if (m_clock.now() >= m_pending[prop].expires) { lapse(prop); continue; }
        m_pending[prop].sent = true;
        const quint64 id = m_pending[prop].id;
        const PropInfo &i = Protocol::info(prop);
        send(Protocol::encode(i.set, QByteArray(1, char(m_pending[prop].value))));
        whileConnected(600, [this, prop, id, get = i.get] { if (isPending(prop, id)) read(get); });
        whileConnected(TruthMs, [this, prop, id] {
            if (isPending(prop, id)) {
                m_pending.remove(prop);
                // Shown so far is what was asked for; it counts as known again once the headphones answer.
                State s = m_state;
                s.live.remove(prop);
                update(s);
            }
            // One setting can switch another off, so read them all.
            for (const PropInfo &i : Protocol::props)
                if (m_state.live.contains(i.prop) || i.prop == prop) read(i.get);
        });
    }
}

void Session::flushEq()
{
    if (!m_curve || m_bandsQueued > 0) return;
    const Curve c = *m_curve;
    m_curve.reset();
    if (m_clock.now() >= m_curveExpires || m_state.wrongModel()) return;
    m_bandsQueued = int(c.size());
    for (int i = 0; i < c.size(); i++)
        send(Protocol::encode(Protocol::EqBand, Protocol::eqBand(int(c.size()), i + 1, SpacePro::MasterDb, c[i]), Protocol::VendorEq));
}

void Session::readMissing()
{
    if (!m_firmwareRead) read(Protocol::GetFirmware);
    for (const PropInfo &i : Protocol::props)
        if (!m_state.live.contains(i.prop)) read(i.get);
    readBattery();
}

void Session::readBattery()
{
    read(Protocol::GetBatteryLeft);
    read(Protocol::GetBatteryRight);
}

void Session::read(quint16 command)
{
    const QByteArray frame = Protocol::encode(command);
    if (!m_queue.contains(frame)) send(frame);
}

void Session::send(const QByteArray &frame)
{
    if (!m_write) return;
    m_queue.append(frame);
    pump();
}

/// Leaves GapMs between writes, as the official app does. The first goes out immediately.
void Session::pump()
{
    if (m_pumping) return;
    while (!m_queue.isEmpty() && m_write) {
        const qint64 wait = m_nextWrite - m_clock.now();
        if (wait > 0) {
            m_pumping = true;
            m_clock.after(int(wait), [this] { m_pumping = false; pump(); });
            return;
        }
        const QByteArray frame = m_queue.takeFirst();
        m_nextWrite = m_clock.now() + GapMs;
        const Write write = m_write; // The write may fail and detach.
        write(frame);
        if (quint8(frame[5]) == Protocol::VendorEq && m_bandsQueued > 0 && --m_bandsQueued == 0) flushEq();
    }
}

void Session::whileConnected(int ms, std::function<void()> block)
{
    m_clock.after(ms, [this, c = m_connection, block = std::move(block)] { if (c == m_connection) block(); });
}

void Session::update(const State &s)
{
    if (s == m_state) return;
    m_state = s;
    m_changed();
}
