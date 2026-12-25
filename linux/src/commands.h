#pragma once
#include <QString>
#include <QStringList>
#include <functional>

class Headset;

/// The command line: "anc on", "game toggle", "eq Rock", "status" and so on.
namespace Commands {
QString usage();
/// Empty if the words are a command, otherwise what is wrong with them.
QString problem(const QStringList &words);
/// Carries a command out and reports what the headphones then say, not merely that it was sent.
void run(Headset *headset, const QStringList &words, std::function<void(int code, QString text)> done);
}
