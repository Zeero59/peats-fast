#include "protocol.h"
#include <algorithm>
#include <cmath>

namespace Protocol {

const std::array<PropInfo, 6> props{{
    {Prop::Anc, 0x0310, 0x0311, true, "anc"},
    {Prop::Game, 0x030E, 0x030F, true, "game"},
    {Prop::Movie, 0x0327, 0x0328, true, "movie"},
    {Prop::Multipoint, 0x0314, 0x0315, true, "multipoint"},
    {Prop::PromptVolume, 0x0319, 0x0320, true, "prompt-volume"},
    {Prop::Ldac, 0x0338, 0x0339, false, "ldac"},
}};

const PropInfo &info(Prop p) { return props[size_t(p)]; }

static void put16(QByteArray &out, int v)
{
    out.append(char(v >> 8));
    out.append(char(v));
}

QByteArray encode(quint16 command, const QByteArray &payload, quint16 vendor)
{
    Q_ASSERT(payload.size() <= 255);
    QByteArray out;
    out.append(char(0xFF)).append(char(0x04)).append(char(0x00)).append(char(payload.size()));
    put16(out, vendor);
    put16(out, command);
    return out + payload;
}

// The scale factors are the firmware's. Q is truncated, as the official app does.
QByteArray eqBand(int count, int index, double masterDb, const Band &b)
{
    QByteArray out;
    out.append(char(count)).append(char(index));
    put16(out, int(std::lround(masterDb * 60)));
    put16(out, b.hz * 3);
    put16(out, int(std::lround(b.gainDb * 60)));
    put16(out, int(b.q * 4096));
    return out;
}

// The useful value is the last byte: replies carry a leading status byte.
std::optional<int> value(const QByteArray &payload)
{
    if (payload.isEmpty()) return std::nullopt;
    return quint8(payload.back());
}

QString text(const QByteArray &payload)
{
    QString s;
    for (char c : payload)
        if (c >= '!' && c <= '~') s += QLatin1Char(c);
    return s;
}
}

QList<Frame> FrameParser::feed(const QByteArray &bytes)
{
    m_buf += bytes;
    QList<Frame> out;
    qsizetype i = 0;
    const auto u8 = [&](qsizetype at) { return quint8(m_buf[at]); };
    for (;;) {
        while (i < m_buf.size() && u8(i) != 0xFF) i++;
        if (m_buf.size() - i < 8) break;
        const int len = u8(i + 3);
        if (m_buf.size() - i < 8 + len) break;
        out.append({quint16(u8(i + 4) << 8 | u8(i + 5)), quint16(u8(i + 6) << 8 | u8(i + 7)), m_buf.mid(i + 8, len)});
        i += 8 + len;
    }
    m_buf.remove(0, i);
    return out;
}

namespace SpacePro {

static Curve curve(int hz9, const Gains &gains)
{
    const int hz[] = {31, 120, 250, 500, 1000, 2000, 4000, 6800, hz9, 12000};
    const double q[] = {1, 1.3, 1.5, 1.5, 1.5, 0.75, 1.5, 4.5, 1.5, 1.5};
    Curve c;
    for (size_t i = 0; i < gains.size(); i++) c.append({hz[i], q[i], gains[i]});
    return c;
}

const QList<Preset> &presets()
{
    static const QList<Preset> all{
        {"Default", curve(9000, {5, -2.5, 0.1, 0.1, 0.1, 2, 0.1, -11, 0.1, 0.1})},
        {"Bass boost", curve(8000, {5, 1, 3, 1, 0.1, 2, 0.1, -11, 0.1, 0.1})},
        {"Bass cut", curve(8000, {2, -4, -3, -1, 0.1, 2, 0.1, -11, 0.1, 0.1})},
        {"Treble boost", curve(8000, {5, -2.5, 0.1, 0.1, 0.1, 4, 2, -8, 2, 2})},
        {"Electronic", curve(8000, {5, 0.5, 2, 1, 0.1, 2, 3, -8, 3, 1})},
        {"Pop", curve(8000, {2, 0.5, 2, 2, 1, 1, -1, -11, 0.1, 0.1})},
        {"Classical", curve(8000, {4, 2, 2, 1, 0.1, -1, -1, -13, -1, 0.1})},
        {"Rock", curve(8000, {4, 2, 3, -1, 0.1, 2, 3, -8, 3, 2})},
        {"Folk", curve(8000, {2, -3, 1, -1, 1, 4, 1, -11, 1, 1})},
    };
    return all;
}

Curve custom(const Gains &userDb)
{
    Curve c = presets().first().curve;
    for (size_t i = 0; i < userDb.size(); i++)
        c[qsizetype(i)].gainDb += std::clamp(userDb[i], double(-UserRangeDb), double(UserRangeDb));
    return c;
}

bool matches(const QString &firmware)
{
    return firmware.toUpper().remove('_').contains("SPACEPRO");
}
}
