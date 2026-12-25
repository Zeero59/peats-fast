#include "app.h"
#include "headset.h"
#include <QApplication>
#include <QDir>
#include <QQmlApplicationEngine>
#include <QQuickItem>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QTest>

/// The real window against the stand-in BlueZ: clicks go in, virtual headphones answer. Run by virtual.sh.
class WindowTest : public QObject {
    Q_OBJECT
    QQuickWindow *m_window = nullptr;

    QQuickItem *find(QQuickItem *in, const std::function<bool(QQuickItem *)> &match)
    {
        for (QQuickItem *i : in->childItems()) {
            if (!i->isVisible()) continue;
            if (match(i)) return i;
            if (QQuickItem *deeper = find(i, match)) return deeper;
        }
        return nullptr;
    }
    QQuickItem *named(const QString &name) { return find(m_window->contentItem(), [&](auto *i) { return i->objectName() == name; }); }
    QQuickItem *text(const QString &text) { return find(m_window->contentItem(), [&](auto *i) { return i->property("text").toString() == text; }); }
    QPoint at(QQuickItem *i, double x = 0.5, double y = 0.5) { return i->mapToScene({i->width() * x, i->height() * y}).toPoint(); }
    void click(QQuickItem *i) { QVERIFY(i); QTest::mouseClick(m_window, Qt::LeftButton, {}, at(i)); }
    void shot(const QString &name)
    {
        const QString dir = qEnvironmentVariable("SCREENS");
        if (dir.isEmpty()) return;
        QDir().mkpath(dir);
        QTest::qWait(400); // Animations
        m_window->grabWindow().save(dir + "/" + name + ".png");
    }

private slots:
    void clicksReachTheHeadphones()
    {
        Headset headset;
        App app(&headset);
        qmlRegisterSingletonInstance("dev.peatsfast", 1, 0, "App", &app);
        QStringList warnings;
        QQmlApplicationEngine engine;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &l) { for (const auto &e : l) warnings << e.toString(); });
        engine.load(QUrl("qrc:/qml/Main.qml"));
        QVERIFY(!engine.rootObjects().isEmpty());
        m_window = qobject_cast<QQuickWindow *>(engine.rootObjects().first());
        QVERIFY(m_window);
        m_window->resize(560, 1150);
        m_window->show();
        QVERIFY(QTest::qWaitForWindowExposed(m_window));

        QTRY_VERIFY_WITH_TIMEOUT(text("Connected") && text("85%"), 5000);
        QTRY_VERIFY(headset.state().live.size() >= 5);
        QCOMPARE(named("modes")->property("selectedIndex").toInt(), 0);
        QVERIFY(!named("ldac"));
        shot("connected");

        click(text("Transparency"));
        QVERIFY(headset.session().pending(Prop::Anc)); // Sent at once,
        QTRY_VERIFY(!headset.session().pending(Prop::Anc)); // and confirmed by the headphones.
        QCOMPARE(headset.state().values[Prop::Anc], int(AncTransparency));
        QCOMPARE(named("modes")->property("selectedIndex").toInt(), 1);
        // A change made elsewhere, such as by the button on the headphones, still shows after a click here.
        headset.set(Prop::Anc, AncOff);
        QTRY_COMPARE(named("modes")->property("selectedIndex").toInt(), 2);

        const bool game = headset.state().values[Prop::Game];
        click(named("game"));
        QTRY_VERIFY(!headset.session().pending(Prop::Game));
        QCOMPARE(bool(headset.state().values[Prop::Game]), !game);
        QCOMPARE(named("game")->property("checked").toBool(), !game);
        headset.set(Prop::Game, game);
        QTRY_COMPARE(named("game")->property("checked").toBool(), game);

        headset.preset("Rock");
        QTRY_COMPARE(named("preset")->property("currentIndex").toInt(), app.presets().indexOf("Rock"));
        QVERIFY(!named("band0"));
        headset.preset("Custom");
        QTRY_VERIFY(named("band0"));
        QTest::qWait(300);
        QQuickItem *bass = named("band0");
        const QPoint from = at(bass), to = at(bass, 0.5, 0.0);
        QTest::mousePress(m_window, Qt::LeftButton, {}, from);
        for (int i = 1; i <= 10; i++) QTest::mouseMove(m_window, from + (to - from) * i / 10, 20);
        QTest::mouseRelease(m_window, Qt::LeftButton, {}, to);
        QTRY_COMPARE(headset.userDb()[0], 12.0);
        QTRY_VERIFY(headset.session().idle());
        QCOMPARE(bass->property("value").toDouble(), 12.0);
        app.setGain(3, -4.5);
        app.setGain(7, 3);
        shot("custom");
        m_window->resize(m_window->minimumWidth(), 700);
        for (const char *mode : {"Noise cancelling", "Transparency", "Off"}) QTRY_VERIFY(text(mode) && at(text(mode), 1).x() < named("modes")->width());
        shot("narrow");

        m_window->hide();
        QCOMPARE(warnings, QStringList());
    }
};

int main(int argc, char **argv)
{
    if (!qEnvironmentVariableIsSet("QT_QUICK_CONTROLS_STYLE")) QQuickStyle::setStyle("org.kde.desktop");
    QApplication app(argc, argv);
    WindowTest test;
    return QTest::qExec(&test, argc, argv);
}
#include "window_test.moc"
