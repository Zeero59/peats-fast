#pragma once
#include <QAction>
#include <QMap>
#include <QMenu>
#include <QObject>
#include <memory>

class Headset;
class KStatusNotifierItem;

/// The icon in Plasma's system tray. It shows the current mode; a click opens the window, a middle
/// click or the wheel changes the mode.
class Tray : public QObject {
    Q_OBJECT
public:
    explicit Tray(Headset *headset);
    ~Tray() override;
    void setShown(bool on);
    static bool available();

signals:
    void clicked();
    void openWanted();
    void quitWanted();

private:
    void draw();
    void step(int by);
    void setMode(int mode);

    Headset *m_headset;
    QMenu m_menu;
    QAction *m_battery;
    QMap<int, QAction *> m_modes;
    KStatusNotifierItem *m_item = nullptr;
};
