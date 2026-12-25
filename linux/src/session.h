#pragma once
#include "protocol.h"
#include <QMap>
#include <QSet>
#include <functional>

struct State {
    bool connected = false;
    bool answered = false; ///< The headphones have answered at least once on this connection.
    bool silent = false;   ///< Connected for a while without any answer.
    std::optional<int> battery;
    QString firmware;
    QMap<Prop, int> values;
    QSet<Prop> live; ///< The settings answered on this connection.

    bool wrongModel() const { return !firmware.isEmpty() && !SpacePro::matches(firmware); }
    bool operator==(const State &) const = default;
};

/// Time, so that a test can supply its own.
struct Clock {
    std::function<qint64()> now;
    std::function<void(int ms, std::function<void()>)> after;
};

/// Everything said to the headphones, apart from opening the channel. It outlives connections.
///
/// A change shows at once and is sent once: a write is never repeated, because the headphones often
/// act on it without confirming, and a repeat would replay the change and its voice prompt. The
/// truth is read back instead. Reads are harmless and are repeated freely.
class Session {
public:
    using Write = std::function<void(const QByteArray &)>;

    Session(Clock clock, State initial, std::function<void()> changed);

    const State &state() const { return m_state; }
    bool pending(Prop p) const { return m_pending.contains(p); }
    bool idle() const { return m_queue.isEmpty() && !m_curve && m_bandsQueued == 0; }

    void attach(Write write);
    void detach();
    void received(const QByteArray &bytes);
    /// Without a connection the change waits up to WaitMs for one, then lapses.
    void set(Prop prop, int value);
    /// While a curve is going out only the newest waits, so dragging a slider cannot pile up.
    void applyEq(const Curve &curve);
    /// Reads again what can change without the app: the buttons on the headphones, and the battery.
    void poll(bool withBattery);

    static constexpr int GapMs = 50, FirstReadMs = 50, SettleMs = 700, SilentMs = 6000, TruthMs = 3000, WaitMs = 15000;

private:
    struct Pending {
        int value;
        std::optional<int> before;
        qint64 expires;
        quint64 id;
        bool sent = false;
    };

    void handle(const Frame &f);
    void battery(const Frame &f, bool left);
    void becomeReady();
    void flush();
    void flushEq();
    void lapse(Prop p);
    void readMissing();
    void readBattery();
    void read(quint16 command);
    void send(const QByteArray &frame);
    void pump();
    void whileConnected(int ms, std::function<void()> block);
    void update(const State &s);
    bool isPending(Prop p, quint64 id) const { return m_pending.contains(p) && m_pending[p].id == id; }

    Clock m_clock;
    State m_state;
    std::function<void()> m_changed;
    Write m_write;
    bool m_ready = false, m_firmwareRead = false, m_leftKnown = false, m_pumping = false;
    quint64 m_connection = 0, m_nextId = 1;
    FrameParser m_parser;
    QList<QByteArray> m_queue;
    qint64 m_nextWrite = 0, m_curveExpires = 0;
    QMap<Prop, Pending> m_pending;
    std::optional<Curve> m_curve;
    int m_bandsQueued = 0;
};
