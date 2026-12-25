#include "commands.h"
#include "headset.h"
#include <QElapsedTimer>

namespace {
const QStringList ancWords{"off", "on", "transparency"};

const PropInfo *find(const QString &word)
{
    for (const PropInfo &i : Protocol::props)
        if (word == i.key) return &i;
    return nullptr;
}

QString presetNamed(const QString &name)
{
    for (const auto &p : SpacePro::presets())
        if (p.name.compare(name, Qt::CaseInsensitive) == 0) return p.name;
    return name.compare(SpacePro::Custom, Qt::CaseInsensitive) == 0 ? SpacePro::Custom : QString();
}

QString shown(Prop p, int v)
{
    if (p == Prop::PromptVolume) return QString::number(v);
    if (p == Prop::Anc) return ancWords.value(v, QString::number(v));
    return v ? "on" : "off";
}

QString status(const Headset &h)
{
    const State &s = h.state();
    QStringList out;
    if (s.battery) out << QString("battery: %1%").arg(*s.battery);
    for (const PropInfo &i : Protocol::props)
        if (s.live.contains(i.prop)) out << QString("%1: %2").arg(i.key, shown(i.prop, s.values[i.prop]));
    if (!h.eq().isEmpty()) out << "eq (last set here): " + h.eq();
    if (!s.firmware.isEmpty()) out << "firmware: " + s.firmware;
    return out.join('\n');
}

QString trouble(const Headset &h)
{
    switch (h.link()) {
    case Link::NoBluetooth: return "No Bluetooth adapter found, or the bluetooth service isn't running.";
    case Link::BluetoothOff: return "Bluetooth is off.";
    case Link::NotPaired: return "No paired Space Pro found.";
    case Link::Away: return "The headphones aren't connected to this computer.";
    default: return "The headphones didn't answer. Another device or app may be controlling them.";
    }
}
}

QString Commands::usage()
{
    return "Usage: peats-fast [--tray]            open the window, or start hidden in the tray\n"
           "       peats-fast COMMAND             change something without the window\n\n"
           "  anc on|transparency|off|cycle\n"
           "  game|movie|multipoint|ldac on|off|toggle\n"
           "  prompt-volume 0-100\n"
           "  eq NAME                             " + [] {
               QStringList n;
               for (const auto &p : SpacePro::presets()) n << p.name;
               return (n << SpacePro::Custom).join(", ");
           }() + "\n"
           "  status\n";
}

QString Commands::problem(const QStringList &w)
{
    if (w == QStringList{"status"}) return {};
    if (w.size() < 2) return "Unknown command.";
    if (w[0] == "eq") return presetNamed(w.mid(1).join(' ')).isEmpty() ? "No such equaliser preset." : QString();
    const PropInfo *i = find(w[0]);
    if (!i || w.size() != 2) return "Unknown command.";
    if (i->prop == Prop::Anc) return ancWords.contains(w[1]) || w[1] == "cycle" ? QString() : "Use on, transparency, off or cycle.";
    if (i->prop == Prop::PromptVolume) {
        bool ok;
        const int v = w[1].toInt(&ok);
        return ok && v >= 0 && v <= 100 ? QString() : "Use a number from 0 to 100.";
    }
    return QStringList{"on", "off", "toggle"}.contains(w[1]) ? QString() : "Use on, off or toggle.";
}

void Commands::run(Headset *h, const QStringList &w, std::function<void(int, QString)> done)
{
    static int serial = 0;
    const QString who = QString("command %1").arg(++serial);
    h->hold(who);

    // A small state machine on a timer: wait for an answer, act, wait for the truth.
    auto *t = new QTimer(h);
    auto time = std::make_shared<QElapsedTimer>();
    time->start();
    auto wanted = std::make_shared<std::optional<int>>();
    const PropInfo *info = find(w[0]);
    const auto finish = [=](int code, const QString &text) {
        t->stop();
        t->deleteLater();
        h->release(who);
        done(code, text);
    };
    QObject::connect(t, &QTimer::timeout, h, [=] {
        const State &s = h->state();
        const bool acted = wanted->has_value();
        if (!acted) {
            const bool settled = h->link() == Link::NoBluetooth || h->link() == Link::BluetoothOff || h->link() == Link::NotPaired || h->link() == Link::Away;
            if ((settled && time->elapsed() > 300) || time->elapsed() > 15000) return finish(1, trouble(*h));
            if (!s.answered) return;
            if (w[0] == "status") {
                // The listed settings answer within a second or two; don't wait for ones that never do.
                bool all = s.battery.has_value() && !s.firmware.isEmpty();
                for (const PropInfo &i : Protocol::props) all &= !i.listed || s.live.contains(i.prop);
                if (all || time->elapsed() > 5000) finish(0, status(*h));
                return;
            }
            if (w[0] == "eq") {
                if (s.firmware.isEmpty() && time->elapsed() < 5000) return;
                if (s.wrongModel()) return finish(1, "These aren't a Space Pro, so the equaliser wasn't changed.");
                h->preset(presetNamed(w.mid(1).join(' ')));
                *wanted = 0;
                return;
            }
            if (!s.live.contains(info->prop)) {
                if (time->elapsed() > 6000) finish(1, "The headphones don't have this setting.");
                return;
            }
            const int now = s.values[info->prop];
            int v;
            if (w[1] == "cycle") v = now == AncOn ? AncTransparency : now == AncTransparency ? AncOff : AncOn;
            else if (w[1] == "toggle") v = !now;
            else if (info->prop == Prop::PromptVolume) v = w[1].toInt();
            else if (info->prop == Prop::Anc) v = int(ancWords.indexOf(w[1]));
            else v = w[1] == "on";
            *wanted = v;
            h->set(info->prop, v);
            return;
        }
        if (w[0] == "eq") {
            if (h->session().idle()) finish(0, "eq: " + h->eq());
            return;
        }
        if (h->session().pending(info->prop)) {
            // A dropped link is normal here: multipoint restarts it.
            return;
        }
        if (!s.live.contains(info->prop) && time->elapsed() < 20000) return;
        const int v = s.values.value(info->prop);
        finish(v == **wanted ? 0 : 1, QString("%1: %2").arg(info->key, shown(info->prop, v)));
    });
    t->start(20);
}
