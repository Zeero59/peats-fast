#include "commands.h"
#include "session.h"
#include <QTest>
#include <map>

// Expected bytes come from recordings of other SoundPEATS models and from the public protocol notes.

struct FakeClock {
    qint64 now = 0;
    std::multimap<qint64, std::function<void()>> jobs;
    Clock clock() { return {[this] { return now; }, [this](int ms, std::function<void()> f) { jobs.emplace(now + ms, std::move(f)); }}; }
    void run(int ms)
    {
        const qint64 end = now + ms;
        while (!jobs.empty() && jobs.begin()->first <= end) {
            auto job = jobs.extract(jobs.begin());
            now = std::max(now, job.key());
            job.mapped()();
        }
        now = end;
    }
};

/// Behaves as the recorded models do: deaf at first, no direct answer to a write, silent on what it lacks.
struct FakeHeadset {
    FakeClock &clock;
    Session &session;
    QMap<quint16, int> values{{0x0310, 0}, {0x030E, 0}, {0x0327, 0}, {0x0314, 0}, {0x0319, 30}};
    QByteArray firmware = "ZKLXSPACEPRO_20250701_v1.0.17";
    bool mute = false, stubborn = false;
    QList<Frame> sets, eq;
    QList<qint64> times;
    qint64 since = 0;

    void connect()
    {
        since = clock.now;
        session.attach([this](const QByteArray &b) { got(FrameParser().feed(b).first()); });
    }
    void say(quint16 command, QByteArray payload)
    {
        clock.clock().after(40, [this, f = Protocol::encode(command, payload)] { session.received(f); });
    }
    void got(const Frame &f)
    {
        times << clock.now;
        if (f.vendor == Protocol::VendorEq) { eq << f; return; }
        for (const PropInfo &i : Protocol::props) {
            if (i.set != f.command) continue;
            sets << f;
            if (!mute && !stubborn && values.contains(i.get)) values[i.get] = quint8(f.payload[0]);
            return;
        }
        if (mute || clock.now - since < 600) return;
        if (f.command == Protocol::GetFirmware) say(0x8309, firmware);
        else if (f.command == Protocol::GetBatteryLeft) say(0x8306, QByteArray::fromHex("0050"));
        else if (f.command == Protocol::GetBatteryRight) say(0x8307, QByteArray::fromHex("00ff"));
        else if (values.contains(f.command)) say(f.command | 0x8000, QByteArray(1, 0) + char(values[f.command]));
    }
};

class Tests : public QObject {
    Q_OBJECT
    FakeClock clock;
    QList<int> shown;
    std::unique_ptr<Session> s;
    std::unique_ptr<FakeHeadset> h;

private slots:
    void init()
    {
        clock = {};
        shown.clear();
        s = std::make_unique<Session>(clock.clock(), State{}, [this] {
            const int v = s->state().values.value(Prop::Anc, -1);
            if (shown.isEmpty() || shown.last() != v) shown << v;
        });
        h.reset(new FakeHeadset{clock, *s});
    }

    void frames()
    {
        QCOMPARE(Protocol::encode(0x0309).toHex(), "ff040000000a0309");
        QCOMPARE(Protocol::encode(0x0311, QByteArray(1, 2)).toHex(), "ff040001000a031102");
        QCOMPARE(Protocol::eqBand(10, 1, 0, {31, 1.8, 3}).toHex(), "0a010000005d00b41ccc");
        QCOMPARE(Protocol::eqBand(10, 10, 0, {16000, 1.8, -6}).toHex(), "0a0a0000bb80fe981ccc");
        QCOMPARE(Protocol::eqBand(9, 9, -2.5, {16000, 1.41, -6}).toHex(), "0909ff6abb80fe98168f");
    }

    void parserHandlesAnySplit()
    {
        const auto stream = QByteArray::fromHex("0001ff030002000a83060055ff040005000a83aa0001ff0203ff030002000a83100002");
        for (int cut = 0; cut <= stream.size(); cut++) {
            FrameParser p;
            auto got = p.feed(stream.left(cut));
            got += p.feed(stream.mid(cut));
            QCOMPARE(got.size(), 3);
            QCOMPARE(got[1].payload.toHex(), "0001ff0203");
            QCOMPARE(got[2].command, 0x8310);
        }
    }

    void readsEverythingDespiteTheDeafStart()
    {
        h->values[0x0310] = 2;
        h->connect();
        clock.run(4000);
        QCOMPARE(s->state().battery, 80);
        QCOMPARE(s->state().values[Prop::Anc], 2);
        QVERIFY(!s->state().wrongModel());
        QVERIFY(!s->state().live.contains(Prop::Ldac));
        QVERIFY(h->sets.isEmpty());
        for (int i = 1; i < h->times.size(); i++) QVERIFY(h->times[i] - h->times[i - 1] >= Session::GapMs);
    }

    void changesAreSentOnceAndAtOnce()
    {
        h->connect();
        clock.run(4000);
        const qint64 t = clock.now;
        s->set(Prop::Anc, 1);
        QCOMPARE(h->times.last(), t);
        clock.run(10000);
        QCOMPARE(h->sets.size(), 1);
        QCOMPARE(s->state().values[Prop::Anc], 1);
        h->mute = true;
        s->set(Prop::Anc, 2);
        clock.run(30000);
        QCOMPARE(h->sets.size(), 2);
    }

    void aRefusedChangeIsNotReportedAsDone()
    {
        h->connect();
        clock.run(4000);
        h->stubborn = true;
        s->set(Prop::Game, 1);
        // As the command line sees it: whenever it counts as settled, the value must be the true one.
        for (int i = 0; i < 500; i++) {
            clock.run(10);
            if (!s->pending(Prop::Game) && s->state().live.contains(Prop::Game)) QCOMPARE(s->state().values[Prop::Game], 0);
        }
        QVERIFY(!s->pending(Prop::Game));
        QCOMPARE(s->state().values[Prop::Game], 0);
    }

    void quickChangesDoNotFlicker()
    {
        h->connect();
        clock.run(4000);
        shown.clear();
        for (int v : {1, 2, 0}) { s->set(Prop::Anc, v); clock.run(100); }
        clock.run(8000);
        QCOMPARE(shown, (QList<int>{1, 2, 0}));
        QCOMPARE(h->sets.size(), 3);
    }

    void aChangeWaitsForAConnectionButNotForever()
    {
        s->set(Prop::Anc, 1);
        clock.run(3000);
        h->connect();
        clock.run(5000);
        QCOMPARE(h->sets.size(), 1);
        s->detach();
        s->set(Prop::Anc, 2);
        clock.run(20000);
        QCOMPARE(s->state().values[Prop::Anc], 1);
        h->connect();
        clock.run(5000);
        QCOMPARE(h->sets.size(), 1);
    }

    void curvesGoOutWholeAndDraggingDoesNotPileUp()
    {
        h->connect();
        clock.run(4000);
        s->applyEq(SpacePro::presets()[1].curve);
        clock.run(2000);
        QCOMPARE(h->eq.size(), 10);
        QCOMPARE(h->eq[0].payload.toHex(), "0a01ff10005d012c1000");
        QCOMPARE(h->eq[7].payload.toHex(), "0a08ff104fb0fd6c4800");
        h->eq.clear();
        for (int i = 1; i <= 20; i++) { Gains g{}; g.fill(i / 2.0); s->applyEq(SpacePro::custom(g)); clock.run(10); }
        clock.run(3000);
        QCOMPARE(h->eq.size(), 20);
        QCOMPARE(h->eq[10].payload.toHex(), "0a01ff10005d03841000");
        QVERIFY(s->idle());
    }

    void anotherModelNeverGetsTheCurves()
    {
        h->firmware = "ZKLXT3PRO_20250428_v0.0.31";
        h->connect();
        clock.run(4000);
        QVERIFY(s->state().wrongModel());
        s->applyEq(SpacePro::presets()[0].curve);
        clock.run(2000);
        QVERIFY(h->eq.isEmpty());
    }

    void saysSoWhenNothingAnswers()
    {
        h->mute = true;
        h->connect();
        clock.run(7000);
        QVERIFY(s->state().silent);
    }

    void commandWords()
    {
        for (const char *good : {"status", "anc on", "anc cycle", "game toggle", "eq bass boost", "eq Custom", "prompt-volume 40"})
            QVERIFY2(Commands::problem(QString(good).split(' ')).isEmpty(), good);
        for (const char *bad : {"", "anc", "anc loud", "eq", "eq loudest", "game 1", "prompt-volume 101", "reset now", "status now"})
            QVERIFY2(!Commands::problem(QString(bad).split(' ')).isEmpty(), bad);
    }
};

QTEST_GUILESS_MAIN(Tests)
#include "tests.moc"
