import QtQuick
import QtQuick.Controls as QQC2
import QtQuick.Layouts
import org.kde.kirigami as Kirigami
import org.kde.kirigamiaddons.formcard as FormCard
import dev.peatsfast

Kirigami.ApplicationWindow {
    id: window

    title: "Space Pro"
    width: Kirigami.Units.gridUnit * 30
    height: Kirigami.Units.gridUnit * 36
    minimumWidth: Kirigami.Units.gridUnit * 23 // The three noise control modes side by side
    minimumHeight: Kirigami.Units.gridUnit * 16

    readonly property bool seen: visible && visibility !== Window.Minimized
    onSeenChanged: App.seen(seen)
    Component.onCompleted: App.seen(seen)

    pageStack.globalToolBar.style: Kirigami.ApplicationHeaderStyle.ToolBar
    pageStack.initialPage: FormCard.FormCardPage {
        id: page
        title: "Space Pro"

        actions: Kirigami.Action {
            text: "Connect"
            icon.name: "network-connect-symbolic"
            visible: App.canConnect
            onTriggered: App.connectDevice()
        }

        Kirigami.InlineMessage {
            objectName: "notice"
            Layout.fillWidth: true
            Layout.maximumWidth: Kirigami.Units.gridUnit * 30
            Layout.alignment: Qt.AlignHCenter
            Layout.margins: Kirigami.Units.largeSpacing
            type: Kirigami.MessageType.Warning
            text: App.notice
            visible: text.length > 0
            actions: Kirigami.Action {
                text: "Connect"
                icon.name: "network-connect-symbolic"
                visible: App.canConnect
                onTriggered: App.connectDevice()
            }
        }

        // The headphones and their battery
        FormCard.FormCard {
            Layout.topMargin: Kirigami.Units.gridUnit

            FormCard.AbstractFormDelegate {
                background: null
                focusPolicy: Qt.NoFocus
                contentItem: RowLayout {
                    spacing: Kirigami.Units.largeSpacing * 2
                    Kirigami.Icon {
                        source: "audio-headphones"
                        implicitWidth: Kirigami.Units.iconSizes.huge
                        implicitHeight: Kirigami.Units.iconSizes.huge
                    }
                    ColumnLayout {
                        spacing: Kirigami.Units.smallSpacing
                        RowLayout {
                            Kirigami.Heading {
                                Layout.fillWidth: true
                                text: App.status
                                level: 2
                            }
                            Kirigami.Heading {
                                text: App.battery < 0 ? "–" : App.battery + "%"
                                level: 2
                                opacity: App.answered ? 1 : 0.6
                                Accessible.name: "Battery " + App.battery + " percent"
                            }
                        }
                        QQC2.ProgressBar {
                            Layout.fillWidth: true
                            from: 0
                            to: 100
                            value: Math.max(0, App.battery)
                            opacity: App.answered ? 1 : 0.6
                            Accessible.ignored: true
                        }
                    }
                }
            }
        }

        FormCard.FormHeader { title: "Noise control" }
        FormCard.FormCard {
            enabled: App.usable
            FormCard.FormRadioSelectorDelegate {
                id: modes
                objectName: "modes"
                // Left to right, against the values the headphones use.
                readonly property list<int> order: [1, 2, 0]
                readonly property int current: App.values.anc === undefined ? -1 : order.indexOf(App.values.anc)
                consistentWidth: window.width > Kirigami.Units.gridUnit * 28
                actions: [
                    Kirigami.Action { text: "Noise cancelling"; icon.name: "dev.peatsfast-anc-symbolic"; onTriggered: App.set("anc", 1) },
                    Kirigami.Action { text: "Transparency"; icon.name: "dev.peatsfast-transparency-symbolic"; onTriggered: App.set("anc", 2) },
                    Kirigami.Action { text: "Off"; icon.name: "dev.peatsfast-off-symbolic"; onTriggered: App.set("anc", 0) }
                ]
                // The selector sets its own index on a click, which would end a plain binding.
                onCurrentChanged: selectedIndex = current
                Component.onCompleted: selectedIndex = current
            }
        }

        FormCard.FormHeader { title: "Modes" }
        FormCard.FormCard {
            enabled: App.usable
            Setting { key: "game"; text: "Game mode"; description: "Less delay between picture and sound"; icon.name: "input-gaming-symbolic" }
            FormCard.FormDelegateSeparator {}
            Setting { key: "movie"; text: "Movie mode"; description: "Sound tuned for films"; icon.name: "video-x-generic-symbolic" }
            FormCard.FormDelegateSeparator {}
            Setting { key: "multipoint"; text: "Two devices at once"; description: "The headphones may reconnect after a change"; icon.name: "network-bluetooth-symbolic" }
            FormCard.FormDelegateSeparator { visible: ldac.visible }
            // Not known to exist on this model, so it appears only once it has answered.
            Setting { id: ldac; key: "ldac"; visible: App.values.ldac !== undefined; text: "LDAC"; description: "Higher quality; can turn other modes off"; icon.name: "audio-x-generic-symbolic" }
        }

        FormCard.FormHeader { title: "Equaliser"; visible: App.hasEqualiser }
        FormCard.FormCard {
            visible: App.hasEqualiser
            enabled: App.usable
            FormCard.FormComboBoxDelegate {
                objectName: "preset"
                readonly property int current: App.presets.indexOf(App.preset)
                text: "Preset"
                model: App.presets
                displayText: currentIndex < 0 ? "Choose…" : currentText
                onCurrentChanged: currentIndex = current
                Component.onCompleted: currentIndex = current
                onActivated: index => App.usePreset(App.presets[index])
            }
            FormCard.FormDelegateSeparator { visible: bands.visible }
            FormCard.AbstractFormDelegate {
                id: bands
                visible: App.preset === "Custom"
                background: null
                focusPolicy: Qt.NoFocus
                contentItem: RowLayout {
                    spacing: 0
                    Repeater {
                        model: App.bandNames
                        ColumnLayout {
                            id: band
                            required property int index
                            required property string modelData
                            readonly property real gain: App.gains[index]
                            Layout.fillWidth: true
                            Layout.preferredWidth: 1
                            QQC2.Label {
                                Layout.alignment: Qt.AlignHCenter
                                text: (band.gain > 0 ? "+" : "") + Number(band.gain).toLocaleString(Qt.locale(), "f", band.gain % 1 ? 1 : 0)
                                font: Kirigami.Theme.smallFont
                            }
                            QQC2.Slider {
                                objectName: "band" + band.index
                                Layout.alignment: Qt.AlignHCenter
                                Layout.preferredHeight: Kirigami.Units.gridUnit * 9
                                orientation: Qt.Vertical
                                from: -12
                                to: 12
                                wheelEnabled: false // The wheel scrolls the page.
                                value: band.gain
                                onMoved: {
                                    App.setGain(band.index, Math.round(value * 2) / 2); // No stepSize: it would draw 48 tick marks.
                                    value = Qt.binding(() => band.gain);
                                }
                                Accessible.name: band.modelData + " Hz"
                            }
                            QQC2.Label {
                                Layout.alignment: Qt.AlignHCenter
                                text: band.modelData
                                font: Kirigami.Theme.smallFont
                                color: Kirigami.Theme.disabledTextColor
                            }
                        }
                    }
                }
            }
            FormCard.FormDelegateSeparator { visible: bands.visible }
            FormCard.FormButtonDelegate {
                visible: bands.visible
                text: "Reset sliders"
                icon.name: "edit-reset-symbolic"
                trailingLogo.visible: false // It opens nothing.
                onClicked: App.flatten()
            }
        }

        FormCard.FormHeader { title: "General" }
        FormCard.FormCard {
            FormCard.FormSliderDelegate {
                id: prompt
                objectName: "prompt"
                readonly property int current: App.values["prompt-volume"] ?? 0
                visible: App.values["prompt-volume"] !== undefined
                enabled: App.usable
                label: "Voice prompt volume"
                valueText: Math.round(value) + "%"
                from: 0
                to: 100
                stepSize: 5
                onCurrentChanged: if (!settle.running) value = current
                Component.onCompleted: value = current
                onMoved: settle.restart()
                // Sent once the slider rests, because the headphones may speak at each change.
                Timer {
                    id: settle
                    interval: 300
                    onTriggered: App.set("prompt-volume", Math.round(prompt.value))
                }
            }
            FormCard.FormDelegateSeparator { visible: prompt.visible }
            FormCard.FormSwitchDelegate {
                text: "Keep in the system tray"
                description: "Starts with the computer. Middle-click the icon to change noise control."
                checked: App.tray
                onToggled: {
                    App.tray = checked;
                    checked = Qt.binding(() => App.tray);
                }
            }
        }
        Item { implicitHeight: Kirigami.Units.gridUnit }
    }

    component Setting: FormCard.FormSwitchDelegate {
        required property string key
        objectName: key
        checked: App.values[key] === 1
        onToggled: {
            App.set(key, checked ? 1 : 0);
            checked = Qt.binding(() => App.values[key] === 1);
        }
    }
}
