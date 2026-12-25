#include "tray.h"
#include "headset.h"
#include <KStatusNotifierItem>
#include <QActionGroup>
#include <QSystemTrayIcon>

namespace {
struct Mode { int value; const char *name, *icon; };
const Mode modes[] = {
    {AncOn, "Noise cancelling", "dev.peatsfast-anc-symbolic"},
    {AncTransparency, "Transparency", "dev.peatsfast-transparency-symbolic"},
    {AncOff, "Off", "dev.peatsfast-off-symbolic"},
};
constexpr int count = int(std::size(modes));
}

Tray::Tray(Headset *headset) : m_headset(headset)
{
    m_battery = m_menu.addSection(QString());
    auto *group = new QActionGroup(this);
    for (const Mode &m : modes) {
        QAction *a = m_modes[m.value] = m_menu.addAction(QIcon::fromTheme(m.icon), m.name);
        a->setCheckable(true);
        group->addAction(a);
        connect(a, &QAction::triggered, this, [this, v = m.value] { setMode(v); });
    }
    m_menu.addSeparator();
    connect(m_menu.addAction(QIcon::fromTheme("window-symbolic"), "Open Peats Fast"), &QAction::triggered, this, &Tray::openWanted);
    connect(m_menu.addAction(QIcon::fromTheme("application-exit-symbolic"), "Quit"), &QAction::triggered, this, &Tray::quitWanted);
    connect(m_headset, &Headset::changed, this, &Tray::draw);
    draw();
}

Tray::~Tray() { setShown(false); }

bool Tray::available() { return QSystemTrayIcon::isSystemTrayAvailable(); }

void Tray::setShown(bool on)
{
    if (on == bool(m_item)) return;
    if (!on) {
        // The item owns its menu and would delete it.
        m_item->setContextMenu(nullptr);
        delete m_item;
        m_item = nullptr;
        return;
    }
    m_item = new KStatusNotifierItem("dev.peatsfast");
    m_item->setCategory(KStatusNotifierItem::Hardware);
    m_item->setStatus(KStatusNotifierItem::Active);
    m_item->setTitle("Space Pro");
    m_item->setStandardActionsEnabled(false);
    m_item->setContextMenu(&m_menu);
    connect(m_item, &KStatusNotifierItem::activateRequested, this, &Tray::clicked);
    connect(m_item, &KStatusNotifierItem::secondaryActivateRequested, this, [this] { step(1); });
    connect(m_item, &KStatusNotifierItem::scrollRequested, this, [this](int delta, Qt::Orientation o) {
        if (o == Qt::Vertical && qAbs(delta) >= 120) step(delta > 0 ? -1 : 1);
    });
    draw();
}

void Tray::step(int by)
{
    const int now = m_headset->state().values.value(Prop::Anc, AncOff);
    int i = 0;
    while (i < count - 1 && modes[i].value != now) i++;
    setMode(modes[(i + by + count) % count].value);
}

void Tray::setMode(int mode)
{
    // Holding for a moment opens the channel; the change waits for it.
    m_headset->hold("tray");
    m_headset->set(Prop::Anc, mode);
    m_headset->release("tray");
}

void Tray::draw()
{
    const State &s = m_headset->state();
    const int now = s.values.value(Prop::Anc, AncOff);
    const QString battery = s.battery ? QString("Battery %1%").arg(*s.battery) : QString("Battery unknown");
    m_battery->setText("Space Pro · " + battery);
    m_modes[now]->setChecked(true);
    if (!m_item) return;
    for (const Mode &m : modes) {
        if (m.value != now) continue;
        m_item->setIconByName(m.icon);
        m_item->setToolTip("audio-headphones", "Space Pro", QString("%1 · %2").arg(m.name, battery));
    }
}
