#pragma once
#include "headset.h"
#include <QObject>
#include <QTimer>
#include <QVariantList>

/// What the window shows and does, as QML sees it.
class App : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString status READ status NOTIFY changed)
    Q_PROPERTY(QString notice READ notice NOTIFY changed)
    Q_PROPERTY(bool canConnect READ canConnect NOTIFY changed)
    Q_PROPERTY(bool usable READ usable NOTIFY changed)
    Q_PROPERTY(bool answered READ answered NOTIFY changed)
    Q_PROPERTY(int battery READ battery NOTIFY changed) ///< -1 while unknown.
    Q_PROPERTY(QVariantMap values READ values NOTIFY changed) ///< By name, only those that are known.
    Q_PROPERTY(bool hasEqualiser READ hasEqualiser NOTIFY changed)
    Q_PROPERTY(QStringList presets READ presets CONSTANT)
    Q_PROPERTY(QString preset READ preset NOTIFY changed)
    Q_PROPERTY(QStringList bandNames READ bandNames CONSTANT)
    Q_PROPERTY(QVariantList gains READ gains NOTIFY gainsChanged)
    Q_PROPERTY(bool tray READ tray WRITE setTray NOTIFY trayChanged)

public:
    explicit App(Headset *headset);

    QString status() const;
    QString notice() const;
    bool canConnect() const { return m_headset->link() == Link::Away; }
    bool usable() const { return m_headset->link() == Link::Connected || m_headset->link() == Link::Connecting; }
    bool answered() const { return m_headset->state().answered; }
    int battery() const { return m_headset->state().battery.value_or(-1); }
    QVariantMap values() const;
    bool hasEqualiser() const { return !m_headset->state().wrongModel(); }
    QStringList presets() const;
    QString preset() const { return m_headset->eq(); }
    QStringList bandNames() const;
    QVariantList gains() const;
    bool tray() const { return m_tray; }
    void setTray(bool on);

    Q_INVOKABLE void set(const QString &name, int value);
    Q_INVOKABLE void usePreset(const QString &name) { m_headset->preset(name); }
    /// Heard while dragging, without flooding the link.
    Q_INVOKABLE void setGain(int band, double db);
    Q_INVOKABLE void flatten();
    Q_INVOKABLE void connectDevice() { m_headset->connectDevice(); }
    /// The control channel is held only while the window can be seen.
    Q_INVOKABLE void seen(bool visible) { visible ? m_headset->hold("window") : m_headset->release("window"); }

signals:
    void changed();
    void gainsChanged();
    void trayChanged(bool on);

private:
    Headset *m_headset;
    Gains m_gains{}; ///< Ahead of the headset's while a slider is moving.
    QTimer m_send;
    bool m_tray = false;
};
