#pragma once
#include <QByteArray>
#include <QList>
#include <QString>
#include <array>
#include <optional>

// The headphones' control protocol. The Android app has the same code in Protocol.kt and SpacePro.kt.

/// One control message: FF, version, flags, payload length, vendor (2), command (2), payload. No checksum.
struct Frame {
    quint16 vendor = 0;
    quint16 command = 0;
    QByteArray payload;
};

struct Band {
    int hz;
    double q;
    double gainDb;
};
using Curve = QList<Band>;
using Gains = std::array<double, 10>;

enum class Prop { Anc, Game, Movie, Multipoint, PromptVolume, Ldac };

struct PropInfo {
    Prop prop;
    quint16 get, set;
    bool listed; ///< SoundPEATS lists it for the Space Pro. The others are used only if the headphones answer them.
    const char *key;
};

enum Anc { AncOff = 0, AncOn = 1, AncTransparency = 2 };

namespace Protocol {
constexpr char SppUuid[] = "00001101-0000-1000-8000-00805f9b34fb";
constexpr quint16 Vendor = 0x000A, VendorEq = 0x001D;
constexpr quint16 GetFirmware = 0x0309, GetBatteryLeft = 0x0306, GetBatteryRight = 0x0307, EqBand = 0x0E02;

// Left out on purpose: voice prompt language (03 22). A T3 Pro, a sibling with the same chip
// vendor, went into a permanent boot loop after it. Factory reset (03 05) is left out too.
extern const std::array<PropInfo, 6> props;
const PropInfo &info(Prop p);

constexpr quint16 reply(quint16 get) { return get | 0x8000; }
QByteArray encode(quint16 command, const QByteArray &payload = {}, quint16 vendor = Vendor);
QByteArray eqBand(int count, int index, double masterDb, const Band &band);
std::optional<int> value(const QByteArray &payload);
QString text(const QByteArray &payload);
}

/// Rebuilds frames from a byte stream: a read may hold half a frame or several.
class FrameParser {
public:
    QList<Frame> feed(const QByteArray &bytes);
    void reset() { m_buf.clear(); }
private:
    QByteArray m_buf;
};

/// The Space Pro's equaliser: SoundPEATS' own curves for firmware code ZKLXSPACEPRO, always ten bands.
namespace SpacePro {
constexpr double MasterDb = -4;
constexpr int UserRangeDb = 12;
inline const QString Custom = QStringLiteral("Custom");

struct Preset { QString name; Curve curve; };
const QList<Preset> &presets(); ///< The first one is the factory tuning; custom sliders are added on top of it.
Curve custom(const Gains &userDb);
/// Whether a firmware string is this model's. The curves are tuned for its drivers and must not go to another.
bool matches(const QString &firmware);
}
