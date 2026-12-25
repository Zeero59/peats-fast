#include "app.h"
#include "commands.h"
#include "headset.h"
#include "tray.h"
#include <KWindowSystem>
#include <QApplication>
#include <QDir>
#include <QFile>
#include <QLocalServer>
#include <QLocalSocket>
#include <QPointer>
#include <QQmlApplicationEngine>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QStandardPaths>
#include <cstdio>
#include <unistd.h>

// One running copy per user. A second one hands it the command, since only one can talk to the headphones.

static QString serverName()
{
    const QString dir = QStandardPaths::writableLocation(QStandardPaths::RuntimeLocation);
    return (dir.isEmpty() ? QDir::tempPath() : dir) + QString("/peats-fast-%1").arg(::getuid());
}

/// Hands words to the running copy. False if there is none.
static bool handOver(const QStringList &words, int &code)
{
    QLocalSocket s;
    s.connectToServer(serverName());
    if (!s.waitForConnected(500)) return false;
    s.write(words.join('\t').toUtf8() + '\n');
    s.waitForBytesWritten(1000);
    QByteArray answer;
    while (s.waitForReadyRead(40000)) answer += s.readAll();
    answer += s.readAll();
    const auto cut = answer.indexOf('\n');
    code = cut < 0 ? 1 : answer.left(cut).toInt();
    const QByteArray text = answer.mid(cut + 1);
    if (!text.isEmpty()) std::fprintf(code ? stderr : stdout, "%s\n", text.constData());
    return true;
}

static QString autostartFile()
{
    return QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation) + "/autostart/dev.peatsfast.desktop";
}

static void setAutostart(bool on)
{
    if (!on) { QFile::remove(autostartFile()); return; }
    QDir().mkpath(QFileInfo(autostartFile()).path());
    QFile f(autostartFile());
    if (f.open(QIODevice::WriteOnly))
        f.write("[Desktop Entry]\nType=Application\nName=Peats Fast\nExec=peats-fast --tray\nIcon=dev.peatsfast\nX-KDE-autostart-phase=2\n");
}

static int runCommand(int argc, char **argv, const QStringList &words)
{
    int code = 0;
    if (handOver(words, code)) return code;
    QCoreApplication app(argc, argv);
    Headset headset;
    Commands::run(&headset, words, [&](int c, const QString &text) {
        std::fprintf(c ? stderr : stdout, "%s\n", qPrintable(text));
        app.exit(c);
    });
    return app.exec();
}

int main(int argc, char **argv)
{
    QStringList words;
    for (int i = 1; i < argc; i++) words << QString::fromLocal8Bit(argv[i]);
    if (words == QStringList{"--help"} || words == QStringList{"-h"}) { std::fputs(qPrintable(Commands::usage()), stdout); return 0; }
    if (words == QStringList{"--version"}) { std::puts("peats-fast " APP_VERSION); return 0; }
    const bool hidden = words == QStringList{"--tray"};
    if (!words.isEmpty() && !hidden) {
        const QString problem = Commands::problem(words);
        if (problem.isEmpty()) return runCommand(argc, argv, words);
        std::fprintf(stderr, "%s\n\n%s", qPrintable(problem), qPrintable(Commands::usage()));
        return 2;
    }

    int code = 0;
    QStringList hello{hidden ? "ping" : "show"};
    if (!hidden && qEnvironmentVariableIsSet("XDG_ACTIVATION_TOKEN")) hello << qEnvironmentVariable("XDG_ACTIVATION_TOKEN");
    if (handOver(hello, code)) return code;

    if (!qEnvironmentVariableIsSet("QT_QUICK_CONTROLS_STYLE")) QQuickStyle::setStyle("org.kde.desktop");
    QApplication app(argc, argv);
    app.setApplicationName("peats-fast");
    app.setApplicationDisplayName("Peats Fast");
    app.setApplicationVersion(APP_VERSION);
    app.setDesktopFileName("dev.peatsfast");
    app.setWindowIcon(QIcon::fromTheme("dev.peatsfast"));
    app.setQuitOnLastWindowClosed(false);
    app.setQuitLockEnabled(false);

    Headset headset;
    App model(&headset);
    QSettings settings("peats-fast", "peats-fast");
    model.setTray(hidden || settings.value("tray", false).toBool());
    qmlRegisterSingletonInstance("dev.peatsfast", 1, 0, "App", &model);

    // The window is loaded when first opened, so that starting in the tray stays light.
    QQmlApplicationEngine engine;
    QQuickWindow *window = nullptr;
    Tray tray(&headset);
    const auto show = [&] {
        if (!window) {
            engine.load(QUrl("qrc:/qml/Main.qml"));
            window = engine.rootObjects().isEmpty() ? nullptr : qobject_cast<QQuickWindow *>(engine.rootObjects().first());
            if (!window) { std::fputs("The window could not be opened. Are kirigami and kirigami-addons installed?\n", stderr); return app.exit(1); }
            QObject::connect(window, &QQuickWindow::visibleChanged, &app, [&](bool visible) {
                // A desktop without a tray would leave no way back to a hidden window.
                if (!visible && !(model.tray() && Tray::available())) app.quit();
            });
        }
        if (window->windowStates() & Qt::WindowMinimized) window->showNormal();
        window->show();
        window->raise();
        KWindowSystem::updateStartupId(window);
        KWindowSystem::activateWindow(window);
    };

    QLocalServer server;
    server.setSocketOptions(QLocalServer::UserAccessOption);
    QLocalServer::removeServer(serverName()); // Left behind by a crash: nobody answered just now.
    server.listen(serverName());
    QObject::connect(&server, &QLocalServer::newConnection, &app, [&] {
        QLocalSocket *s = server.nextPendingConnection();
        QObject::connect(s, &QLocalSocket::disconnected, s, &QObject::deleteLater);
        QObject::connect(s, &QLocalSocket::readyRead, s, [&, s] {
            if (!s->canReadLine()) return;
            const QStringList words = QString::fromUtf8(s->readLine()).trimmed().split('\t');
            const auto answer = [s = QPointer<QLocalSocket>(s)](int code, const QString &text) {
                if (!s) return;
                s->write(QByteArray::number(code) + '\n' + text.toUtf8());
                s->disconnectFromServer();
            };
            if (words.first() == "show") {
                // The new copy's permission to come to the front, handed on.
                if (words.size() > 1) qputenv("XDG_ACTIVATION_TOKEN", words[1].toUtf8());
                show();
                return answer(0, {});
            }
            if (words == QStringList{"ping"}) return answer(0, {});
            const QString problem = Commands::problem(words);
            if (!problem.isEmpty()) return answer(2, problem);
            Commands::run(&headset, words, answer);
        });
    });

    const auto toggle = [&] { if (window && window->isVisible() && window->isActive()) window->hide(); else show(); };
    QObject::connect(&tray, &Tray::clicked, &app, toggle);
    QObject::connect(&tray, &Tray::openWanted, &app, show);
    QObject::connect(&tray, &Tray::quitWanted, &app, &QApplication::quit);
    tray.setShown(model.tray());
    QObject::connect(&model, &App::trayChanged, &app, [&](bool on) {
        settings.setValue("tray", on);
        tray.setShown(on);
        setAutostart(on);
    });

    if (!hidden) show();
    return app.exec();
}
