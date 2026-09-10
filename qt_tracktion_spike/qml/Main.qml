import QtQuick
import QtQuick.Window
import QtQuick.Controls.Basic
import QtQuick.Effects
import QtMultimedia

// Spike UI: deliberately styled to answer "can a native C++ app look good?"
// Every visual here is GPU-composited QML — no web, no browser.
Window {
    id: root
    width: 1400
    height: 860
    // The layout is dense by design (every DAW's top bar is). Rather than
    // shrinking content to survive silly widths, refuse to go below a size the
    // UI actually works at.
    minimumWidth: 1120
    minimumHeight: 680
    visible: true
    title: audioEngine.projectName + (audioEngine.projectDirty ? " •" : "")
           + " — Qt + Tracktion spike"
    color: root.background

    // ---- design tokens: ONE source of truth, theme-aware ----
    // Every colour in this file comes from here. Adding light mode later would
    // have meant touching every component, so it's built in from the start.
    property bool darkMode: Qt.application.arguments.indexOf("--light") < 0

    readonly property color background: darkMode ? "#0e0f13" : "#eef0f4"
    readonly property color surface:    darkMode ? "#16181f" : "#ffffff"
    readonly property color surfaceHi:  darkMode ? "#1e212b" : "#e8ebf1"
    readonly property color stroke:     darkMode ? "#2a2e3a" : "#ccd2dc"
    readonly property color textHi:     darkMode ? "#e9eaf0" : "#12141a"
    readonly property color textDim:    darkMode ? "#8b90a0" : "#5f6675"
    readonly property color accent:     darkMode ? "#ff7a3d" : "#e8641f"
    readonly property color onAccent:   darkMode ? "#1a1005" : "#ffffff"
    // the clip/timeline lane — dark grey, clearly distinct from the header
    readonly property color timeline:   darkMode ? "#101218" : "#dfe3ea"
    readonly property color fieldBg:    darkMode ? "#11131a" : "#f2f4f8"
    readonly property color fieldBgHot: darkMode ? "#242833" : "#e2e6ee"
    readonly property color statusOk:   darkMode ? "#6fcf7a" : "#1f8f3a"
    readonly property color statusWarn: darkMode ? "#e0c040" : "#a67c00"
    readonly property color statusBad:  darkMode ? "#e05252" : "#c22b2b"
    readonly property int   radius:     10


    FontLoader { id: ui }

    // ---- frosted backdrop used by every popup ----
    // Blurs the live app content behind a dialog rather than just dimming it.
    component Scrim: Item {
        property Item sourceItem: null
        signal dismissed
        anchors.fill: parent

        ShaderEffectSource {
            id: grab
            anchors.fill: parent
            sourceItem: parent.sourceItem
            live: true
            hideSource: false
            visible: false
        }
        MultiEffect {
            anchors.fill: parent
            source: grab
            blurEnabled: true
            blur: 1.0
            blurMax: 40
            saturation: -0.2
        }
        Rectangle {
            anchors.fill: parent
            color: "black"
            opacity: 0.35
        }
        MouseArea { anchors.fill: parent; onClicked: parent.dismissed() }
    }

    // ---- shared track-type card ----
    // A settings row: label, one-line explanation, and a switch on the right.
    component SettingSwitch: Item {
        id: sw
        property string label: ""
        property string detail: ""
        property bool checked: false
        signal toggled (bool value)

        width: parent ? parent.width : 300
        height: Math.max(34, txt.height)

        Column {
            id: txt
            anchors { left: parent.left; right: knob.left; rightMargin: 14
                      verticalCenter: parent.verticalCenter }
            spacing: 2
            Text {
                text: sw.label
                color: root.textHi; font.pixelSize: 12; font.bold: true
            }
            Text {
                width: parent.width
                text: sw.detail
                visible: sw.detail !== ""
                wrapMode: Text.WordWrap
                color: root.textDim; font.pixelSize: 10
            }
        }

        Rectangle {
            id: knob
            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
            width: 42; height: 24; radius: 12
            color: sw.checked ? root.accent : root.fieldBg
            border.color: sw.checked ? root.accent : root.stroke
            border.width: 1
            Behavior on color { ColorAnimation { duration: 130 } }

            Rectangle {
                width: 18; height: 18; radius: 9
                y: 3
                x: sw.checked ? parent.width - width - 3 : 3
                color: sw.checked ? root.onAccent : root.textDim
                Behavior on x { NumberAnimation { duration: 130; easing.type: Easing.OutCubic } }
                Behavior on color { ColorAnimation { duration: 130 } }
            }

            MouseArea {
                anchors.fill: parent
                anchors.margins: -6
                cursorShape: Qt.PointingHandCursor
                onClicked: sw.toggled(!sw.checked)
            }
        }
    }

    component TypeCard: Rectangle {
        property string title: ""
        property string sub: ""
        property bool enabled: true
        signal picked

        width: 200; height: 88
        radius: root.radius
        color: !enabled ? root.surface
             : cardMa.pressed ? Qt.darker(root.surfaceHi, 1.1)
             : cardMa.containsMouse ? root.surfaceHi : root.surface
        border.width: 1
        border.color: (enabled && cardMa.containsMouse) ? root.accent : root.stroke
        opacity: enabled ? 1 : 0.45
        Behavior on color { ColorAnimation { duration: 120 } }
        Behavior on border.color { ColorAnimation { duration: 120 } }

        Column {
            anchors { left: parent.left; leftMargin: 14; right: parent.right; rightMargin: 12
                      verticalCenter: parent.verticalCenter }
            spacing: 5
            Text { text: title; color: root.textHi; font.pixelSize: 13; font.bold: true }
            Text {
                text: sub; color: root.textDim; font.pixelSize: 10
                width: parent.width; wrapMode: Text.WordWrap
            }
        }
        MouseArea {
            id: cardMa
            anchors.fill: parent
            hoverEnabled: true
            enabled: parent.enabled
            cursorShape: Qt.PointingHandCursor
            onClicked: parent.picked()
        }
    }

    // ---- the three track types, used by BOTH the start screen and the + button ----
    // One definition, so the two entry points can never drift apart.
    component TrackTypePicker: Row {
        spacing: 12
        TypeCard {
            title: "Audio"
            sub: "Record or import audio"
            onPicked: { audioEngine.addAudioTrack(); root.pickerOpen = false }
        }
        TypeCard {
            title: "MIDI"
            sub: "Instrument track — 4OSC"
            onPicked: { audioEngine.addMidiTrack(); root.pickerOpen = false }
        }
    }

    property bool pickerOpen: false
    property bool devicePickerOpen: false
    property bool openPickerOpen: false

    // ---- piano roll ----
    property bool pianoRollOpen: false
    property int  pianoRollTrack: -1
    property int  pianoRollClip: -1
    property int  pianoRollSelectedNote: -1

    // Bounds-checked, so a stale index from a deleted/moved clip can't crash a
    // binding — it just reads as "nothing to show" until the Connections below
    // closes the roll outright.
    function pianoRollClipData () {
        if (pianoRollTrack < 0 || pianoRollTrack >= audioEngine.tracks.length)
            return null
        var t = audioEngine.tracks[pianoRollTrack]
        if (pianoRollClip < 0 || pianoRollClip >= t.clips.length)
            return null
        var c = t.clips[pianoRollClip]
        return c.midi === true ? c : null
    }

    function openPianoRoll (t, c) {
        pianoRollTrack = t
        pianoRollClip = c
        pianoRollSelectedNote = -1
        pianoRollOpen = true
        // rollFlick is only ever created ONCE (it's a plain nested Item, not
        // a Loader, so it exists from app startup regardless of pianoRollOpen)
        // — its own Component.onCompleted fired back then, using whatever
        // clip (none) was open at the time. Recentering has to happen HERE,
        // on every actual open, not there. callLater covers the very first
        // call, before rollFlick's id binding is guaranteed resolvable.
        Qt.callLater(function () { if (typeof rollFlick !== "undefined") rollFlick.recenterOnNotes() })
    }
    function closePianoRoll () {
        pianoRollOpen = false
        pianoRollSelectedNote = -1
    }

    // The clip the roll is showing can vanish out from under it — deleted,
    // or moved so its index no longer points at a MIDI clip. Same
    // invalidate-on-structural-change rule the selection models use.
    Connections {
        target: audioEngine
        function onTracksChanged() {
            if (root.pianoRollOpen && root.pianoRollClipData() === null)
                root.closePianoRoll()
        }
    }

    // recentProjects() is a call, not a property, so it needs an explicit
    // refresh trigger rather than picking up changes on its own.
    property var projectList: []
    function refreshProjectList () { projectList = audioEngine.recentProjects() }
    Component.onCompleted: refreshProjectList()
    Connections {
        target: audioEngine
        function onProjectDirtyChanged() { if (!audioEngine.projectDirty) root.refreshProjectList() }
        function onProjectNameChanged() { root.refreshProjectList() }
    }
    property bool settingsOpen: false
    // self-test state (declared on root: the Timers below reference root.*)
    property bool selfTest: Qt.application.arguments.indexOf("--selftest") >= 0
    property int  probeCount: 0
    property real startPos: 0
    // Grid/snap toggle — snapping applies to drops and clip drags.
    property bool snapEnabled: true

    // ---- selection ----
    // Clips are identified by (track, clip) index pairs. Indices shift whenever
    // the structure changes, so the selection is cleared on tracksChanged
    // rather than trying to track moving targets.
    property var selectedClips: []          // [{t, c}, ...]
    property var selectedTracks: []         // [trackIndex, ...]

    // ---- track reorder drag ----
    property bool trackDragActive: false
    property int  trackDragFrom: -1
    property int  trackDragTo: -1

    function clipSelected (t, c) {
        for (var i = 0; i < selectedClips.length; ++i)
            if (selectedClips[i].t === t && selectedClips[i].c === c) return true
        return false
    }
    // Clips, tracks and time ranges are three alternatives, never combined:
    // picking one drops the other two. Otherwise Delete has to guess which of
    // them you meant, and it guesses wrong.
    function selectClip (t, c, additive) {
        clearRange()
        selectedTracks = []
        if (!additive) { selectedClips = [{t: t, c: c}]; return }
        if (clipSelected(t, c)) {
            selectedClips = selectedClips.filter(function (s) { return !(s.t === t && s.c === c) })
        } else {
            var next = selectedClips.slice(); next.push({t: t, c: c}); selectedClips = next
        }
    }
    function trackSelected (t) { return selectedTracks.indexOf(t) >= 0 }
    function selectTrack (t, additive) {
        clearRange()
        selectedClips = []
        if (!additive) { selectedTracks = [t]; return }
        var i = selectedTracks.indexOf(t)
        var next = selectedTracks.slice()
        if (i >= 0) next.splice(i, 1); else next.push(t)
        selectedTracks = next
    }
    function clearSelection () { selectedClips = []; selectedTracks = [] }

    // Makes clips the engine just created the new selection, so a duplicate or
    // paste can be repeated straight away without re-clicking anything.
    function selectPairs (pairs) {
        clearRange()      // same rule as selectClip: never both at once
        var out = []
        for (var i = 0; i + 1 < pairs.length; i += 2)
            out.push({t: pairs[i], c: pairs[i + 1]})
        selectedClips = out
    }

    // Flattens the clip selection into the [track, clip, ...] form the engine
    // takes.
    function clipPairs () {
        var out = []
        for (var i = 0; i < selectedClips.length; ++i) {
            out.push(selectedClips[i].t)
            out.push(selectedClips[i].c)
        }
        return out
    }

    // Delete acts on whatever is selected: clips, tracks, or both. Tracks go
    // last, since deleting one shifts every track index below it.
    function deleteSelection () {
        var tracksToGo = selectedTracks.slice()
        deleteSelectedClips()
        if (tracksToGo.length > 0) {
            selectedTracks = []
            audioEngine.deleteTracks(tracksToGo)
        }
    }

    function deleteSelectedClips () {
        if (selectedClips.length === 0) return
        var pairs = []
        for (var i = 0; i < selectedClips.length; ++i) {
            pairs.push(selectedClips[i].t)
            pairs.push(selectedClips[i].c)
        }
        selectedClips = []
        audioEngine.deleteClips(pairs)
    }

    // Structural changes invalidate index-based selection.
    Connections {
        target: audioEngine
        function onTracksChanged() {
            root.selectedClips = []
            root.selectedTracks = []
        }
    }

    // ---- time-range selection (drag on empty lane space, like Ableton) ----
    property bool rangeDragging: false      // mid-drag
    property bool rangeValid: false         // a committed range exists
    property int  rangeTrackA: -1
    property int  rangeTrackB: -1
    property real rangeStartSec: 0
    property real rangeEndSec: 0

    readonly property int  rangeTrackLo: Math.min(rangeTrackA, rangeTrackB)
    readonly property int  rangeTrackHi: Math.max(rangeTrackA, rangeTrackB)
    readonly property real rangeLoSec: Math.min(rangeStartSec, rangeEndSec)
    readonly property real rangeHiSec: Math.max(rangeStartSec, rangeEndSec)
    readonly property bool hasRange: rangeValid && (rangeHiSec - rangeLoSec) > 0.001

    function clearRange () { rangeValid = false; rangeDragging = false }

    // Where a paste lands: the selected track if there is one, otherwise the
    // top of the current range, otherwise the first track.
    readonly property int currentTrack: {
        if (selectedTracks.length > 0) return Math.min.apply(null, selectedTracks)
        if (hasRange) return rangeTrackLo
        if (selectedClips.length > 0) return selectedClips[0].t
        return 0
    }

    Shortcut {
        sequences: ["Delete", "Backspace"]
        enabled: !root.typing && !root.pianoRollOpen
        onActivated: {
            if (root.hasRange) {
                audioEngine.deleteRange(root.rangeTrackLo, root.rangeTrackHi,
                                        root.rangeLoSec, root.rangeHiSec)
            } else {
                root.deleteSelection()
            }
        }
    }
    Shortcut {
        // Same keys, redirected: while the roll is open, Delete removes the
        // selected note instead of falling through to the arrangement.
        sequences: ["Delete", "Backspace"]
        enabled: root.pianoRollOpen && root.pianoRollSelectedNote >= 0
        onActivated: {
            audioEngine.removeNote(root.pianoRollTrack, root.pianoRollClip,
                                   root.pianoRollSelectedNote)
            root.pianoRollSelectedNote = -1
        }
    }
    Shortcut {
        sequence: StandardKey.Copy            // Cmd+C
        enabled: !root.typing
        onActivated: {
            if (root.hasRange)
                audioEngine.copyRange(root.rangeTrackLo, root.rangeTrackHi,
                                      root.rangeLoSec, root.rangeHiSec)
            else if (root.selectedClips.length > 0)
                audioEngine.copyClips(root.clipPairs())
        }
    }
    Shortcut {
        sequence: StandardKey.Paste           // Cmd+V
        enabled: !root.typing
        // Always at the playhead, on the current track — the same rule whether
        // the copy came from a clip or from a time range.
        // Exactly at the playhead, not snapped — if you parked the playhead
        // somewhere deliberately, that's where the paste belongs.
        onActivated: {
            var at = audioEngine.positionSeconds
            var span = audioEngine.clipboardSpanSeconds()
            root.selectPairs(audioEngine.paste(root.currentTrack, at))
            // Leave the playhead at the end of what was just pasted, so
            // holding Cmd+V lays material down end to end instead of
            // stacking it all on the same spot.
            if (span > 0)
                audioEngine.seekSeconds(at + span)
        }
    }
    Shortcut {
        sequence: "Ctrl+G"                    // Cmd+G on macOS
        enabled: root.selectedTracks.length >= 2
        onActivated: {
            var groupNum = root.groupSpans().length + 1
            var members = audioEngine.groupTracks(root.selectedTracks, "Group " + groupNum)
            if (members.length > 0) root.selectedTracks = members
        }
    }
    Shortcut {
        sequence: "Ctrl+Shift+G"              // Cmd+Shift+G on macOS
        enabled: root.selectedTracks.length > 0
        onActivated: audioEngine.ungroupTracks(root.selectedTracks)
    }
    Shortcut {
        // A movie clip and its demuxed audio start out linked by default
        // (importVideoFile); this breaks that bond so the two can be moved
        // independently. Works from either end of the pair — unlinkClips
        // clears the tag on both sides regardless of which one is selected.
        sequence: "Ctrl+Alt+L"                // Cmd+Option+L on macOS
        enabled: !root.typing && root.selectedClips.length > 0
        onActivated: {
            for (var i = 0; i < root.selectedClips.length; ++i)
                audioEngine.unlinkClips(root.selectedClips[i].t, root.selectedClips[i].c)
        }
    }
    Shortcut {
        // Marks the current time-range selection as musical (BPM grid on) or,
        // if it's already fully musical, clears it back to visual/timecode —
        // the same selection tool already used for copy/delete/duplicate,
        // just a new thing to do with it, so there's no new UI to build.
        sequence: "Ctrl+M"                    // Cmd+M on macOS
        enabled: !root.typing && root.hasRange
        onActivated: {
            var midSec = (root.rangeLoSec + root.rangeHiSec) / 2
            var alreadyMusical = audioEngine.isMusical(midSec)
            audioEngine.setMusicalRegion(root.rangeLoSec, root.rangeHiSec, !alreadyMusical)
        }
    }
    Shortcut {
        sequence: "Ctrl+D"                    // Cmd+D on macOS
        enabled: !root.typing
        // The selection moves onto the copy, the way Ableton does it: hold
        // Cmd+D and the material walks forward filling the space.
        onActivated: {
            if (root.hasRange) {
                var span = root.rangeHiSec - root.rangeLoSec
                audioEngine.duplicateRange(root.rangeTrackLo, root.rangeTrackHi,
                                           root.rangeLoSec, root.rangeHiSec)
                root.rangeStartSec = root.rangeLoSec + span
                root.rangeEndSec = root.rangeHiSec + span
                root.rangeValid = true
            } else if (root.selectedClips.length > 0) {
                root.selectPairs(audioEngine.duplicateClipsAfter(root.clipPairs()))
            }
        }
    }
    Shortcut {
        sequence: "Escape"
        onActivated: {
            if (root.pianoRollOpen) { root.closePianoRoll(); return }
            root.clearSelection(); root.clearRange()
        }
    }
    // --debug-wheel prints raw scroll deltas, so we can see what the device
    // actually reports instead of guessing.
    readonly property bool debugWheel: Qt.application.arguments.indexOf("--debug-wheel") >= 0

    // True while a numeric field has the keyboard: Space must type a space and
    // Delete must erase a character, not start playback or delete a clip.
    //
    // This used to be a hand-maintained counter, incremented on entering edit
    // mode and decremented on leaving. It leaked: the VOL/PAN fields live in
    // ListView delegates, so anything that rebuilds the track model while a
    // field is being edited destroys the delegate and the decrement never
    // runs. The counter stuck above zero and Space and Delete stayed dead for
    // the rest of the session. Reading the focused item can't drift — if the
    // field goes away, so does the focus.
    readonly property bool typing: activeFocusItem !== null
                                   && activeFocusItem.objectName === "ptFieldInput"

    // ---- drag state ----
    // Where a file being dragged in would land, and where a clip being moved is.
    property int  dropTrack: -1        // -1 => would create a new track
    property real dropStartSec: 0
    property real dropDurationSec: 0
    property bool dropActive: false

    // ---- clip drag ghost ----
    // A clip lives inside its own (clipped) lane, so moving it vertically can't
    // be shown in place. This floating ghost is what makes a track-to-track drag
    // visible: it follows the pointer's lane while the real clip stays put.
    property bool  clipDragActive: false
    property real  clipDragStartSec: 0
    property real  clipDragLenSec: 0
    property string clipDragName: ""
    property color clipDragColour: root.accent
    property bool  clipDragDuplicating: false

    // ---- multi-clip drag ----
    // Grabbing one clip can move a whole set: everything a time range covers,
    // or every clip in a multi-selection. Captured on press, because indices
    // shift the moment anything moves.
    property var dragSet: []          // [t, c, t, c, ...] as the engine wants it
    property var dragGhosts: []       // [{t, start, len, name}, ...] for drawing
    property bool dragFromRange: false
    // True when the drag came from a range or a multi-selection — even if that
    // set happens to hold a single clip. Counting clips got this wrong: a range
    // with one clip in it is still a range drag, and the range must follow.
    property bool dragIsSet: false

    // ---- live trim, shared by every clip in the set ----
    property bool trimActive: false
    property real trimDeltaStart: 0
    property real trimDeltaEnd: 0

    // Contiguous runs of the same non-empty groupId, for the bracket overlay.
    // groupTracks() keeps members adjacent, so a simple linear scan finds them.
    function groupSpans () {
        var ts = audioEngine.tracks
        var spans = []
        var i = 0
        while (i < ts.length) {
            var gid = ts[i].groupId
            if (!gid) { i++; continue }
            var start = i
            while (i < ts.length && ts[i].groupId === gid) i++
            spans.push({ groupId: gid, name: ts[start].groupName, start: start, end: i - 1 })
        }
        return spans
    }

    // A dropped video routes to importVideoFile (movie+linked-audio track
    // pair) instead of importFileAt (a plain wave clip). Checked by
    // extension — audioEngine has no cheap "is this a video" probe on the
    // QML side, and the common container extensions cover the real cases.
    function isVideoFile (url) {
        var path = url.toString().toLowerCase()
        var exts = [".mp4", ".mov", ".m4v", ".avi", ".mkv", ".webm"]
        for (var i = 0; i < exts.length; ++i)
            if (path.endsWith(exts[i]))
                return true
        return false
    }

    // Pitch <-> y inside the small clip preview on the timeline. The piano
    // roll has its own full-keyboard mapping — this one only windows around
    // whatever notes a clip already has, for the tiny inline rendering.
    function pitchWindow (clipData) {
        return { lo: Math.max(0, (clipData.lowPitch || 48) - 2),
                 hi: Math.min(127, (clipData.highPitch || 72) + 2) }
    }

    // ---- device panel ----
    // trackDevices/deviceParameters are calls rather than properties, so the
    // panel keeps its own copy and refreshes on the engine's devicesChanged.
    property var panelDevices: []
    property int panelDeviceIndex: 0      // which device's parameters are open
    property var panelParams: []
    property int panelAddSlot: -1         // which "+" opened the picker

    readonly property int panelTrack: selectedTracks.length > 0 ? selectedTracks[0] : -1

    function refreshDevices () {
        if (panelTrack < 0) { panelDevices = []; panelParams = []; return }
        panelDevices = audioEngine.trackDevices(panelTrack)
        if (panelDeviceIndex >= panelDevices.length)
            panelDeviceIndex = Math.max(0, panelDevices.length - 1)
        refreshParams()
    }
    function refreshParams () {
        panelParams = (panelTrack >= 0 && panelDeviceIndex < panelDevices.length)
                      ? audioEngine.deviceParameters(panelTrack, panelDeviceIndex) : []
    }

    onPanelTrackChanged: { panelDeviceIndex = 0; refreshDevices() }

    Connections {
        target: audioEngine
        function onDevicesChanged() { root.refreshDevices() }
    }

    // ---- movie viewport ----
    // Not gated on selection like the device panel — the point is to watch
    // the video while working on OTHER tracks (mixing, adding FX), so it
    // shows whichever movie track exists regardless of what's selected.
    property bool movieViewportOpen: false
    readonly property int movieTrackIndex: {
        for (var i = 0; i < audioEngine.tracks.length; ++i)
            if (audioEngine.tracks[i].kind === "movie") return i
        return -1
    }

    function inDragSet (t, c) {
        for (var i = 0; i + 1 < dragSet.length; i += 2)
            if (dragSet[i] === t && dragSet[i + 1] === c) return true
        return false
    }
    property int  dragBaseTrack: 0    // topmost / earliest corner of the set,
    property real dragBaseStart: 0    // so an Option-drag can paste it back down
    property real dragDeltaSec: 0
    property int  dragTrackDelta: 0
    property real dragStartSec: 0     // where the grabbed clip began

    // Commits a clip drag. Lives here rather than inline in the MouseArea so
    // both paths (single clip, and a set from a range or a multi-selection)
    // can be exercised without a mouse.
    function finishClipDrag (t, c, newStart, target, dup) {
        var set = dragSet
        var isSet = dragIsSet
        var wasRange = dragFromRange
        var baseT = dragBaseTrack
        var baseS = dragBaseStart
        var startWas = dragStartSec

        dragSet = []
        dragGhosts = []
        dragFromRange = false
        dragIsSet = false
        dragDeltaSec = 0
        dragTrackDelta = 0

        var deltaSec = newStart - startWas
        var trackDelta = (target >= 0) ? target - t : 0

        if (!isSet) {
            // A lone clip, dragged on its own: this is the only path that can
            // drop past the last track to make a new one.
            if (dup) audioEngine.duplicateClip(t, c, target, newStart)
            else     audioEngine.moveClip(t, c, target, newStart)
            return
        }

        if (dup) {
            // Copy keeps the set's shape, so pasting at the moved corner
            // reproduces it.
            audioEngine.copyClips(set)
            selectPairs(audioEngine.paste(baseT + trackDelta, baseS + deltaSec))
            return
        }

        var moved = audioEngine.moveClipsBy(set, deltaSec, trackDelta)

        if (wasRange) {
            // The range travels with the material inside it.
            rangeStartSec += deltaSec
            rangeEndSec += deltaSec
            rangeTrackA = Math.max(0, rangeTrackA + trackDelta)
            rangeTrackB = Math.max(0, rangeTrackB + trackDelta)
            rangeValid = true
        } else {
            selectPairs(moved)
        }
    }

    // Test helper: prints clip layout, range and selection in one line.
    function dragReport (tag) {
        var t = audioEngine.tracks, out = []
        for (var i = 0; i < t.length; ++i) {
            var cs = []
            for (var j = 0; j < t[i].clips.length; ++j)
                cs.push(t[i].clips[j].start.toFixed(1) + ".." + t[i].clips[j].end.toFixed(1))
            out.push(i + ":[" + cs.join(" ") + "]")
        }
        console.log("DRAGTEST " + tag + "  " + out.join("  ")
                    + "  | range " + (hasRange
                        ? (rangeLoSec.toFixed(1) + ".." + rangeHiSec.toFixed(1)
                           + " tracks " + rangeTrackLo + "-" + rangeTrackHi)
                        : "none")
                    + " | selClips " + selectedClips.length)
    }

    function buildDragSet (t, c) {
        dragSet = []
        dragGhosts = []
        dragFromRange = false
        dragIsSet = false

        var allTracks = audioEngine.tracks
        dragStartSec = (t >= 0 && t < allTracks.length && c >= 0
                        && c < allTracks[t].clips.length)
                       ? allTracks[t].clips[c].start : 0

        var pairs = null

        // A clip inside the active time range drags the whole range's content.
        if (hasRange && t >= rangeTrackLo && t <= rangeTrackHi) {
            var inR = audioEngine.clipsInRange(rangeTrackLo, rangeTrackHi,
                                               rangeLoSec, rangeHiSec)
            for (var i = 0; i + 1 < inR.length; i += 2) {
                if (inR[i] === t && inR[i + 1] === c) { pairs = inR; dragFromRange = true; break }
            }
        }
        // Otherwise, grabbing one of several selected clips drags them all.
        if (pairs === null && clipSelected(t, c) && selectedClips.length > 1)
            pairs = clipPairs()

        if (pairs === null) { dragSet = [t, c]; return }

        dragIsSet = true


        dragSet = pairs

        // Ghost geometry, read once from the model. Built into a local array
        // and assigned in one go: mutating a var property in place doesn't
        // notify anything bound to it.
        var tracks = audioEngine.tracks
        var ghosts = []
        var minT = 1e9, minS = 1e12
        for (var k = 0; k + 1 < pairs.length; k += 2) {
            var ti = pairs[k], ci = pairs[k + 1]
            if (ti < 0 || ti >= tracks.length) continue
            var clips = tracks[ti].clips
            if (ci < 0 || ci >= clips.length) continue
            var cl = clips[ci]
            ghosts.push({ t: ti, start: cl.start, len: cl.end - cl.start,
                          name: cl.name, grabbed: (ti === t && ci === c) })
            if (ti < minT) minT = ti
            if (cl.start < minS) minS = cl.start
        }
        dragBaseTrack = minT
        dragBaseStart = minS
        dragGhosts = ghosts
    }

    Shortcut {
        sequence: StandardKey.Undo            // Cmd+Z
        onActivated: audioEngine.undo()
    }
    Shortcut {
        sequence: StandardKey.Redo            // Cmd+Shift+Z
        onActivated: audioEngine.redo()
    }
    Shortcut {
        sequence: StandardKey.Preferences     // Cmd+,
        onActivated: { audioEngine.refreshDevices(); root.settingsOpen = true }
    }
    Shortcut {
        sequence: StandardKey.Save            // Cmd+S
        onActivated: audioEngine.saveProject()
    }
    Shortcut {
        sequence: StandardKey.SaveAs          // Cmd+Shift+S
        onActivated: audioEngine.saveProjectAs(audioEngine.projectName)
    }
    Shortcut {
        sequence: StandardKey.Open            // Cmd+O
        onActivated: root.openPickerOpen = true
    }

    Shortcut {
        sequence: "Space"
        enabled: !root.typing && audioEngine.engineReady
        onActivated: audioEngine.togglePlay()
    }

    Shortcut {
        sequence: "Return"
        enabled: !root.typing
        // Rewind AND bring the view back with it, so the playhead is actually
        // on screen rather than parked off to the left somewhere.
        onActivated: {
            audioEngine.seekSeconds(0)
            lanesArea.xOffset = 0
        }
    }

    // ---- drag & drop import: the intended way to add audio ----
    DropArea {
        id: fileDrop
        anchors.fill: parent
        z: 900

        // Where the pointer currently is, in lanesArea coordinates.
        function updateTarget (x, y) {
            var p = mapToItem(lanesArea, x, y)
            root.dropStartSec = lanesArea.snap((p.x - lanesArea.headerWidth - 1 + lanesArea.xOffset) / lanesArea.pxPerSecond)
            root.dropTrack = (p.x < lanesArea.headerWidth) ? -1 : lanesArea.trackIndexAtY(p.y)
            root.dropActive = true
        }

        onEntered: (drag) => {
            if (!drag.hasUrls) { drag.accepted = false; return }
            drag.accept(Qt.CopyAction)
            updateTarget(drag.x, drag.y)
            root.dropDurationSec = drag.urls.length > 0
                ? audioEngine.getFileDurationSeconds(drag.urls[0]) : 0
        }
        onPositionChanged: (drag) => updateTarget(drag.x, drag.y)
        onExited: root.dropActive = false

        onDropped: (drop) => {
            root.dropActive = false
            if (!drop.hasUrls) return

            // Land on the hovered track at the hovered time; if the pointer
            // isn't over an existing track, each file gets a new one. A video
            // always gets its own new movie+audio track pair regardless of
            // what's hovered — dropping a video ONTO an existing single track
            // doesn't have a sensible meaning the way an audio drop does.
            for (var i = 0; i < drop.urls.length; ++i) {
                if (root.isVideoFile(drop.urls[i])) {
                    audioEngine.importVideoFile(drop.urls[i], -1, root.dropStartSec)
                    // Why drag in a video and not want to see it? Opens right
                    // away rather than waiting for the (async) import to land.
                    root.movieViewportOpen = true
                } else {
                    audioEngine.importFileAt(drop.urls[i], root.dropTrack, root.dropStartSec)
                }
            }
            root.dropTrack = -1
            drop.accept(Qt.CopyAction)
        }
    }

    // ---- clip drag ghost: shows the target lane during a track-to-track move ----
    Item {
        anchors.fill: parent
        z: 890
        visible: root.clipDragActive

        Rectangle {
            visible: root.dropTrack >= 0
            x: lanesArea.x + lanesArea.headerWidth + 1
               + root.clipDragStartSec * lanesArea.pxPerSecond - lanesArea.xOffset
            y: lanesArea.y + lanesArea.rulerHeight
               + root.dropTrack * lanesArea.rowHeight - lanes.contentY + 4
            width: Math.max(4, root.clipDragLenSec * lanesArea.pxPerSecond)
            height: lanesArea.rowHeight - 9
            radius: 4
            color: Qt.rgba(root.clipDragColour.r, root.clipDragColour.g, root.clipDragColour.b, 0.45)
            border.color: root.accent; border.width: 2

            Text {
                anchors { left: parent.left; leftMargin: 6; top: parent.top; topMargin: 4 }
                text: (root.clipDragDuplicating ? "+ " : "") + root.clipDragName
                color: root.textHi; font.pixelSize: 10; font.bold: true
            }
        }

        // The rest of a multi-clip drag: one ghost each, all offset by the
        // same amount as the clip actually under the pointer.
        Repeater {
            model: root.dragGhosts.length > 1 ? root.dragGhosts : []
            Rectangle {
                required property var modelData
                visible: !modelData.grabbed && root.dropTrack >= 0
                x: lanesArea.x + lanesArea.headerWidth + 1
                   + (modelData.start + root.dragDeltaSec) * lanesArea.pxPerSecond
                   - lanesArea.xOffset
                y: lanesArea.y + lanesArea.rulerHeight
                   + (modelData.t + root.dragTrackDelta) * lanesArea.rowHeight
                   - lanes.contentY + 4
                width: Math.max(4, modelData.len * lanesArea.pxPerSecond)
                height: lanesArea.rowHeight - 9
                radius: 4
                color: Qt.rgba(root.accent.r, root.accent.g, root.accent.b, 0.30)
                border.color: root.accent; border.width: 2

                Text {
                    anchors { left: parent.left; leftMargin: 6; top: parent.top; topMargin: 4 }
                    text: (root.clipDragDuplicating ? "+ " : "") + modelData.name
                    color: root.textHi; font.pixelSize: 10; font.bold: true
                }
            }
        }

        // "release here for a new track"
        Rectangle {
            visible: root.dropTrack < 0 && !root.dragIsSet
            x: lanesArea.x + lanesArea.headerWidth + 1
               + root.clipDragStartSec * lanesArea.pxPerSecond - lanesArea.xOffset
            y: lanesArea.y + lanesArea.rulerHeight
               + audioEngine.tracks.length * lanesArea.rowHeight - lanes.contentY + 4
            width: Math.max(4, root.clipDragLenSec * lanesArea.pxPerSecond)
            height: lanesArea.rowHeight - 9
            radius: 4
            color: Qt.rgba(root.accent.r, root.accent.g, root.accent.b, 0.18)
            border.color: root.accent; border.width: 2
            Text {
                anchors.centerIn: parent
                text: "new track"
                color: root.textHi; font.pixelSize: 10; font.bold: true
            }
        }
    }

    // ---- time-range selection overlay ----
    Item {
        anchors.fill: parent
        z: 880
        visible: root.hasRange
        clip: true

        Rectangle {
            x: lanesArea.x + lanesArea.headerWidth + 1
               + root.rangeLoSec * lanesArea.pxPerSecond - lanesArea.xOffset
            width: Math.max(2, (root.rangeHiSec - root.rangeLoSec) * lanesArea.pxPerSecond)
            y: lanesArea.y + lanesArea.rulerHeight - lanes.contentY
               + root.rangeTrackLo * lanesArea.rowHeight
            height: (root.rangeTrackHi - root.rangeTrackLo + 1) * lanesArea.rowHeight

            color: Qt.rgba(root.accent.r, root.accent.g, root.accent.b, 0.18)
            border.color: root.accent
            border.width: 1

            // The length readout, so a selection can be made to a known size.
            Rectangle {
                anchors { left: parent.left; top: parent.top; margins: 3 }
                width: lenText.width + 10; height: 15; radius: 3
                color: root.accent
                visible: parent.width > width + 10
                Text {
                    id: lenText
                    anchors.centerIn: parent
                    text: (root.rangeHiSec - root.rangeLoSec).toFixed(2) + "s"
                    color: root.onAccent; font.pixelSize: 9; font.bold: true
                }
            }
        }
    }

    // ---- group brackets: a coloured strip spanning a group's tracks, with a
    // renameable label at the top ----
    Item {
        anchors.fill: parent
        z: 30    // above track rows, below drag overlays

        Repeater {
            model: root.groupSpans()

            Item {
                required property var modelData
                readonly property color tint: [ "#c77dff", "#4cc9f0", "#f77f00", "#80ed99" ]
                                              [Math.abs(modelData.groupId.charCodeAt(0)
                                                        + modelData.groupId.charCodeAt(4)) % 4]

                x: lanesArea.x + 3
                y: lanesArea.y + lanesArea.rulerHeight - lanes.contentY
                   + modelData.start * lanesArea.rowHeight
                width: 5
                height: (modelData.end - modelData.start + 1) * lanesArea.rowHeight
                visible: y + height > lanesArea.y && y < lanesArea.y + lanesArea.height

                Rectangle {
                    anchors.fill: parent
                    radius: 2.5
                    color: parent.tint
                    opacity: 0.85
                }

                // Group name, rotated to run along the bracket like a spine
                // label — reads without eating header width from the tracks.
                Item {
                    id: labelBox
                    width: parent.height - 8
                    height: 15
                    anchors.centerIn: parent
                    rotation: -90

                    Rectangle {
                        anchors.fill: parent
                        radius: 3
                        color: parent.parent.tint
                        visible: !nameEdit.visible
                    }
                    Text {
                        anchors.centerIn: parent
                        visible: !nameEdit.visible
                        text: modelData.name
                        color: "#101014"
                        font.pixelSize: 10; font.bold: true
                        elide: Text.ElideRight
                        width: parent.width - 6

                        MouseArea {
                            anchors.fill: parent
                            cursorShape: Qt.PointingHandCursor
                            onDoubleClicked: {
                                nameEdit.text = modelData.name
                                nameEdit.visible = true
                                nameEdit.forceActiveFocus()
                                nameEdit.selectAll()
                            }
                        }
                    }
                    TextInput {
                        id: nameEdit
                        anchors.fill: parent
                        visible: false
                        color: root.textHi
                        font.pixelSize: 10; font.bold: true
                        horizontalAlignment: Text.AlignHCenter
                        verticalAlignment: Text.AlignVCenter
                        selectByMouse: true
                        onAccepted: {
                            if (text.trim().length > 0)
                                audioEngine.renameGroupAt(modelData.start, text.trim())
                            visible = false
                        }
                        Keys.onEscapePressed: visible = false
                        onActiveFocusChanged: if (!activeFocus) visible = false
                    }
                }
            }
        }
    }

    // ---- track reorder indicator: a line showing where the track will land ----
    Item {
        anchors.fill: parent
        z: 892
        visible: root.trackDragActive && root.trackDragTo >= 0

        // One line per selected track, each at where that track will land.
        Repeater {
            model: root.selectedTracks
            Rectangle {
                required property var modelData
                readonly property int landsAt: Math.max(0, Math.min(
                    audioEngine.tracks.length - 1,
                    modelData + root.trackDragTo - root.trackDragFrom))

                x: lanesArea.x
                width: lanesArea.headerWidth
                height: 3
                radius: 1.5
                color: root.accent
                y: lanesArea.y + lanesArea.rulerHeight - lanes.contentY
                   + (landsAt + (root.trackDragTo > root.trackDragFrom ? 1 : 0))
                     * lanesArea.rowHeight - 1
            }
        }
    }

    // ---- drop preview: shows exactly where the file will land ----
    Item {
        anchors.fill: parent
        z: 901
        visible: root.dropActive

        Rectangle {   // ghost clip at the target position
            visible: root.dropTrack >= 0
            x: lanesArea.x + lanesArea.headerWidth + 1
               + root.dropStartSec * lanesArea.pxPerSecond - lanesArea.xOffset
            y: lanesArea.y + lanesArea.rulerHeight
               + root.dropTrack * lanesArea.rowHeight - lanes.contentY + 4
            width: root.dropDurationSec > 0
                ? Math.max(4, root.dropDurationSec * lanesArea.pxPerSecond) : 150
            height: lanesArea.rowHeight - 9
            radius: 4
            color: Qt.rgba(root.accent.r, root.accent.g, root.accent.b, 0.22)
            border.color: root.accent; border.width: 2

            Text {
                anchors.centerIn: parent
                text: "drop here"
                color: root.textHi; font.pixelSize: 10; font.bold: true
            }
        }

        Rectangle {   // "will create a new track" hint
            visible: root.dropTrack < 0
            anchors.horizontalCenter: parent.horizontalCenter
            y: lanesArea.y + lanesArea.rulerHeight
               + Math.min(audioEngine.tracks.length, 8) * lanesArea.rowHeight
               - lanes.contentY + 8
            width: newTrackLabel.width + 30; height: 34
            radius: 6
            color: root.surface
            border.color: root.accent; border.width: 1
            Text {
                id: newTrackLabel
                anchors.centerIn: parent
                text: "drop to add a new track"
                color: root.textHi; font.pixelSize: 11; font.bold: true
            }
        }
    }

    // Explicit background: Window.color alone isn't part of contentItem, so
    // anything grabbing the scene (or compositing it) would see through it.
    // Full-window background. Animating this Rectangle (rather than the
    // read-only token) is what cross-fades the theme switch.
    // Everything the popups blur behind. Kept as one item so a ShaderEffect
    // can capture it — capturing the whole window would include the popup
    // itself and feed back on itself.
    Item {
        id: appContent
        anchors.fill: parent

        Rectangle {
            anchors.fill: parent
            color: root.background
            z: -1
            Behavior on color { ColorAnimation { duration: 180 } }
        }

        // ---- screenshot mode (--shot), for verifying themes ----
        Timer {
            running: Qt.application.arguments.indexOf("--shot") >= 0
            interval: 1500; repeat: false
            onTriggered: {
                if (Qt.application.arguments.indexOf("--empty") < 0)
                    audioEngine.loadTestAudio()
                // --selected renders the selection state, so it can be checked
                // in a screenshot instead of by clicking around.
                // --dragtest drives the real drag entry points (buildDragSet +
                // finishClipDrag) with no mouse, so both release paths can be
                // checked the same way the engine ones are.
                if (Qt.application.arguments.indexOf("--dragtest") >= 0) {
                    audioEngine.deleteTracks([0])            // drop the --shot clip
                    audioEngine.importFileAt("file:///private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short3s.wav", -1, 4.0)    // track 0: 4..7
                    audioEngine.addAudioTrack()
                    audioEngine.importFileAt("file:///private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short3s.wav", 1, 8.0)     // track 1: 8..11

                    root.dragReport("SETUP")

                    // --- A: drag a clip that sits inside an active range ---
                    root.rangeTrackA = 0; root.rangeTrackB = 1
                    root.rangeStartSec = 2.0; root.rangeEndSec = 16.0
                    root.rangeValid = true
                    root.buildDragSet(1, 0)
                    console.log("DRAGTEST setA:", JSON.stringify(root.dragSet),
                                "fromRange:", root.dragFromRange)
                    root.finishClipDrag(1, 0, 28.0, 1, false)   // clip 8 -> 28, +20s
                    root.dragReport("A: range drag +20s (range must move to 22..36)")

                    // --- B: the stale-range case — a clip selection while a
                    //     range is still on screen ---
                    root.rangeTrackA = 0; root.rangeTrackB = 1
                    root.rangeStartSec = 2.0; root.rangeEndSec = 16.0
                    root.rangeValid = true
                    root.selectPairs([0, 0, 1, 0])
                    root.dragReport("B: selectPairs with a range up (range must clear)")

                    // --- C: a range holding exactly ONE clip. Still a range
                    //     drag, so the range has to follow it. ---
                    audioEngine.deleteTracks([0, 1])
                    audioEngine.importFileAt("file:///private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short3s.wav", -1, 4.0)   // one track, 4..7
                    root.clearSelection()
                    root.rangeTrackA = 0; root.rangeTrackB = 0
                    root.rangeStartSec = 2.0; root.rangeEndSec = 10.0
                    root.rangeValid = true
                    root.dragReport("C: before (range 2..10, one clip 4..7)")

                    root.buildDragSet(0, 0)
                    console.log("DRAGTEST setC:", JSON.stringify(root.dragSet),
                                "fromRange:", root.dragFromRange, "isSet:", root.dragIsSet)
                    root.finishClipDrag(0, 0, 14.0, 0, false)      // 4 -> 14, +10s
                    root.dragReport("C: after +10s (range must be 12..20)")

                    // --- D: the Space/Delete guard. Put a track field into
                    //     edit mode, then rebuild the model under it — the old
                    //     counter leaked here and killed both shortcuts. ---
                    // Collect every field, then take the LAST one: the first
                    // is the TEMPO field in the top bar, which isn't in a
                    // delegate and so never gets destroyed.
                    var found = []
                    function findFields (item) {
                        if (item.objectName === "ptFieldInput") found.push(item)
                        for (var i = 0; i < item.children.length; ++i)
                            findFields(item.children[i])
                    }
                    findFields(root.contentItem)
                    var fld = found.length > 0 ? found[found.length - 1] : null
                    console.log("DRAGTEST D: field inputs found:", found.length,
                                "| using a track field | typing:", root.typing)
                    if (fld) {
                        fld.parent.editing = true
                        fld.forceActiveFocus()
                        console.log("DRAGTEST D: while editing, typing =", root.typing,
                                    "(expect true -> Space/Delete disabled)")
                        // Anything structural rebuilds the delegates.
                        audioEngine.importFileAt("file:///private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short3s.wav", -1, 40.0)
                        console.log("DRAGTEST D: after model rebuild, typing =", root.typing,
                                    "(expect false -> Space/Delete work again)")
                    }
                    Qt.quit()
                }
                // --midishot: a MIDI track with notes, for checking the drawing.
                if (Qt.application.arguments.indexOf("--midi") >= 0) {
                    audioEngine.addMidiTrack()
                    var mt = audioEngine.tracks.length - 1
                    audioEngine.addMidiClip(mt, 0, 8)
                    var pitches = [60, 64, 67, 72, 67, 64, 60, 55]
                    for (var i = 0; i < pitches.length; ++i)
                        audioEngine.addNote(mt, 0, pitches[i], i * 0.9, 0.8, 60 + i * 8)
                    audioEngine.addMidiClip(mt, 10, 4)
                }
                if (Qt.application.arguments.indexOf("--movieclip") >= 0) {
                    audioEngine.importVideoFile(
                        "file:///private/tmp/claude-501/-Users-tomastaraba-projekty/"
                        + "8f85da0a-cdc9-46e7-8a3f-f8d4584404cd/scratchpad/test_video.mp4", -1, 0.0)
                }
                if (Qt.application.arguments.indexOf("--movieviewport") >= 0) {
                    audioEngine.importVideoFile(
                        "file:///private/tmp/claude-501/-Users-tomastaraba-projekty/"
                        + "8f85da0a-cdc9-46e7-8a3f-f8d4584404cd/scratchpad/test_video.mp4", -1, 0.0)
                    root.movieViewportOpen = true
                }
                // Drive the actual start-screen template card, not just the
                // engine calls it wraps, so the click path is checked too.
                if (Qt.application.arguments.indexOf("--template") >= 0) {
                    function findCards (item, out) {
                        if (item.picked !== undefined && item.title !== undefined) out.push(item)
                        for (var i = 0; i < item.children.length; ++i) findCards(item.children[i], out)
                    }
                    var cards = []
                    findCards(root.contentItem, cards)
                    var stems = null
                    for (var i = 0; i < cards.length; ++i)
                        if (cards[i].title === "4-Track Stems") stems = cards[i]
                    console.log("TEMPLATETEST found card:", stems !== null)
                    if (stems) stems.picked()
                    var names = []
                    for (var t = 0; t < audioEngine.tracks.length; ++t) names.push(audioEngine.tracks[t].name)
                    console.log("TEMPLATETEST tracks after click:", JSON.stringify(names))
                }
                // Drives the real UI-facing bits: title bar dirty marker, the
                // start-screen project list reactively refreshing, and the
                // dirty state clearing on save — not just the engine calls.
                if (Qt.application.arguments.indexOf("--saveui") >= 0) {
                    console.log("SAVEUITEST dirty before any edit:", audioEngine.projectDirty)
                    audioEngine.addAudioTrack()
                    console.log("SAVEUITEST dirty after adding a track:", audioEngine.projectDirty,
                                "(expect true)")
                    console.log("SAVEUITEST title:", root.title)

                    console.log("SAVEUITEST projectList before save:", JSON.stringify(root.projectList))
                    audioEngine.saveProjectAs("SPIKE_QMLTEST_delete_me")
                    console.log("SAVEUITEST dirty after save:", audioEngine.projectDirty, "(expect false)")
                    console.log("SAVEUITEST title after save:", root.title, "(no trailing bullet)")
                    console.log("SAVEUITEST projectList after save:",
                                JSON.stringify(root.projectList), "(should include the new name)")

                }
                if (Qt.application.arguments.indexOf("--group") >= 0) {
                    audioEngine.addAudioTrack()
                    audioEngine.addAudioTrack()
                    var m = audioEngine.groupTracks([0, 1, 2], "Drums")
                    root.selectedTracks = m
                }
                if (Qt.application.arguments.indexOf("--panel") >= 0) {
                    audioEngine.addMidiTrack()
                    audioEngine.addDevice(0, "reverb", 99)
                    root.selectTrack(0, false)
                    // Drive a fader drag through the exact code the MouseArea
                    // uses, so the interaction path is checked end to end.
                    var before = audioEngine.deviceParameters(0, 0)[0]
                    audioEngine.setDeviceParameter(0, 0, 0, 0.9)
                    var after = audioEngine.deviceParameters(0, 0)[0]
                    console.log("PANELTEST param0 before=" + before.value.toFixed(3)
                                + " text='" + before.text + "'  after=" + after.value.toFixed(3)
                                + " text='" + after.text + "'")
                }
                // Opens the ADD DEVICE picker with whatever's already in the
                // on-disk plugin cache (loadPluginCache() in the AudioEngine
                // constructor already loaded it) — no fresh scan here, since
                // scanForPlugins() is a real multi-minute blocking call on a
                // plugin-heavy machine and this is just a UI screenshot check.
                if (Qt.application.arguments.indexOf("--pluginpicker") >= 0) {
                    audioEngine.addAudioTrack()
                    root.selectTrack(0, false)
                    root.panelAddSlot = 0
                    root.devicePickerOpen = true
                    console.log("PLUGINPICKERTEST scannedPluginCount:", audioEngine.scannedPluginCount,
                                "deviceListCache length:", root.deviceListCache.length)
                }
                if (Qt.application.arguments.indexOf("--pluginfilter") >= 0) {
                    audioEngine.addAudioTrack()
                    root.selectTrack(0, false)
                    root.panelAddSlot = 0
                    root.devicePickerOpen = true
                    filterInput.text = "ott"
                    console.log("PLUGINFILTERTEST matches for 'ott':", root.filteredDeviceList.length)
                }
                // Adds a real scanned plugin (found via the on-disk cache, no
                // fresh scan) and confirms the ↗ open-editor button actually
                // renders in the device chain once trackDevices() reports
                // hasEditor=true.
                if (Qt.application.arguments.indexOf("--pluginchain") >= 0) {
                    audioEngine.addAudioTrack()
                    var devs = audioEngine.availableDevices()
                    var ott = null
                    for (var i = 0; i < devs.length; ++i)
                        if (devs[i].external && devs[i].format === "VST3" && devs[i].name === "OTT") ott = devs[i]
                    if (ott) {
                        audioEngine.addDevice(0, ott.type, 0)
                        root.selectTrack(0, false)
                        var dd = audioEngine.trackDevices(0)
                        console.log("PLUGINCHAINTEST device:", JSON.stringify(dd[0]))
                    } else {
                        console.log("PLUGINCHAINTEST OTT not found in availableDevices()")
                    }
                }
                if (Qt.application.arguments.indexOf("--exportuitest") >= 0) {
                    audioEngine.loadTestAudio()
                    root.settingsOpen = true

                    console.log("EXPORTUITEST prefill matches defaultExportPath():",
                                exportPathInput.text === audioEngine.defaultExportPath(),
                                "(" + exportPathInput.text + ")")

                    // Same cycling logic the bit-depth button uses.
                    var beforeDepth = audioEngine.exportBitDepth
                    var next = { 16: 24, 24: 32, 32: 16 }
                    audioEngine.exportBitDepth = next[audioEngine.exportBitDepth] || 16
                    console.log("EXPORTUITEST bit depth", beforeDepth, "-> ", audioEngine.exportBitDepth,
                                "(expect 24 -> 32)")

                    // The exact call the Export button's own onClicked makes,
                    // with a field-sourced path rather than a hardcoded one.
                    exportPathInput.text = "/tmp/spike_exportuitest.wav"
                    var ok = audioEngine.renderToFile(exportPathInput.text, -1, -1)
                    console.log("EXPORTUITEST renderToFile via field text ->", ok,
                                "| status:", audioEngine.status)
                }
                if (Qt.application.arguments.indexOf("--pianoroll") >= 0) {
                    audioEngine.addMidiTrack()
                    var rmt = audioEngine.tracks.length - 1
                    audioEngine.addMidiClip(rmt, 0, 8)
                    var rpitches = [60, 64, 67, 72, 67, 64, 60, 55]
                    for (var ri = 0; ri < rpitches.length; ++ri)
                        audioEngine.addNote(rmt, 0, rpitches[ri], ri * 0.9, 0.8, 60 + ri * 8)
                    root.openPianoRoll(rmt, 0)
                }
                // Drives moveNote/resizeNote/setNoteVelocity through the SAME
                // QML->engine->tracksChanged->model-refresh path a real drag
                // uses (just without the actual mouse drag), then selects the
                // note so the screenshot also proves selection styling still
                // applies to the right index after the model refreshes.
                if (Qt.application.arguments.indexOf("--rollmove") >= 0) {
                    audioEngine.addMidiTrack()
                    var mmt = audioEngine.tracks.length - 1
                    audioEngine.addMidiClip(mmt, 0, 8)
                    audioEngine.addNote(mmt, 0, 60, 1.0, 1.0, 100)
                    root.openPianoRoll(mmt, 0)

                    var before = root.pianoRollClipData().notes[0]
                    console.log("ROLLMOVETEST before: pitch=" + before.pitch
                                + " start=" + before.start.toFixed(3) + " end=" + before.end.toFixed(3))

                    audioEngine.moveNote(mmt, 0, 0, 67, 3.0)
                    audioEngine.resizeNote(mmt, 0, 0, 4.5)
                    audioEngine.setNoteVelocity(mmt, 0, 0, 30)
                    root.pianoRollSelectedNote = 0

                    var after = root.pianoRollClipData().notes[0]
                    console.log("ROLLMOVETEST after: pitch=" + after.pitch
                                + " start=" + after.start.toFixed(3) + " end=" + after.end.toFixed(3)
                                + " velocity=" + after.velocity
                                + " (expect pitch=67 start=3.000 end=4.500 velocity=30)")
                }
                if (Qt.application.arguments.indexOf("--rollclose") >= 0) {
                    audioEngine.addMidiTrack()
                    var cmt = audioEngine.tracks.length - 1
                    audioEngine.addMidiClip(cmt, 0, 8)
                    audioEngine.addNote(cmt, 0, 60, 0, 1, 100)
                    root.openPianoRoll(cmt, 0)
                    console.log("ROLLCLOSE opened:", root.pianoRollOpen,
                                " clipData null?", root.pianoRollClipData() === null)

                    // Deleting the clip out from under the roll must close it.
                    audioEngine.deleteClips([cmt, 0])
                    console.log("ROLLCLOSE after deleteClips: open=", root.pianoRollOpen,
                                " (expect false)")

                    // Reopen, then invalidate by deleting the TRACK instead.
                    audioEngine.addMidiTrack()
                    var cmt2 = audioEngine.tracks.length - 1
                    audioEngine.addMidiClip(cmt2, 0, 8)
                    root.openPianoRoll(cmt2, 0)
                    audioEngine.deleteTracks([cmt2])
                    console.log("ROLLCLOSE after deleteTracks: open=", root.pianoRollOpen,
                                " (expect false)")

                    // Reopen, then move the clip via moveClip to a track that
                    // still exists but no longer holds a MIDI clip at that
                    // index (simulated by just deleting it again).
                    audioEngine.addMidiTrack()
                    var cmt3 = audioEngine.tracks.length - 1
                    audioEngine.addMidiClip(cmt3, 0, 8)
                    root.openPianoRoll(cmt3, 0)
                    console.log("ROLLCLOSE still open with a valid clip: open=", root.pianoRollOpen,
                                " (expect true)")
                    Qt.quit()
                }
                if (Qt.application.arguments.indexOf("--range") >= 0) {
                    audioEngine.addAudioTrack()
                    root.rangeTrackA = 0; root.rangeTrackB = 1
                    root.rangeStartSec = 2.0; root.rangeEndSec = 6.5
                    root.rangeValid = true
                }
                // A musical region in the middle of an otherwise visual/
                // timecode timeline — proves the ruler and per-row grid really
                // do switch mid-timeline, not just at the ends.
                if (Qt.application.arguments.indexOf("--regions") >= 0) {
                    audioEngine.addAudioTrack()
                    audioEngine.setMusicalRegion(4.0, 12.0, true)
                    lanesArea.pxPerSecond = 60
                }
                if (Qt.application.arguments.indexOf("--settings") >= 0)
                    root.settingsOpen = true
                if (Qt.application.arguments.indexOf("--selected") >= 0) {
                    root.selectClip(0, 0, false)
                    root.selectTrack(0, false)
                }
                shotTimer.start()
            }
        }
        Timer {
            id: shotTimer
            interval: 900; repeat: false
            property int movieRetries: 0
            onTriggered: {
                // importVideoFile is async (ffmpeg); a fixed delay would be a
                // guess. Poll briefly instead — bounded, so a genuine failure
                // still falls through to grabbing whatever state exists.
                if ((Qt.application.arguments.indexOf("--movieclip") >= 0
                     || Qt.application.arguments.indexOf("--movieviewport") >= 0)
                    && audioEngine.tracks.length < 2 && movieRetries < 20) {
                    movieRetries++
                    shotTimer.start()
                    return
                }
                // --movieviewport additionally waits for Qt Multimedia's own
                // async media load (mediaStatus) — the ffmpeg-demux wait above
                // only covers the ENGINE side; the QML MediaPlayer loading the
                // actual video file is a second, separate async step.
                if (Qt.application.arguments.indexOf("--movieviewport") >= 0
                    && viewportPlayer.mediaStatus !== MediaPlayer.LoadedMedia
                    && viewportPlayer.mediaStatus !== MediaPlayer.BufferedMedia
                    && movieRetries < 40) {
                    movieRetries++
                    shotTimer.start()
                    return
                }

                var f = "/tmp/spike_" + (root.darkMode ? "dark" : "light")
                        + (Qt.application.arguments.indexOf("--empty") >= 0 ? "_empty" : "")
                        + (Qt.application.arguments.indexOf("--selected") >= 0 ? "_selected" : "")
                        + (Qt.application.arguments.indexOf("--settings") >= 0 ? "_settings" : "")
                        + (Qt.application.arguments.indexOf("--range") >= 0 ? "_range" : "")
                        + (Qt.application.arguments.indexOf("--midi") >= 0 ? "_midi" : "")
                        + (Qt.application.arguments.indexOf("--panel") >= 0 ? "_panel" : "")
                        + (Qt.application.arguments.indexOf("--group") >= 0 ? "_group" : "")
                        + (Qt.application.arguments.indexOf("--pianoroll") >= 0 ? "_pianoroll" : "")
                        + (Qt.application.arguments.indexOf("--rollmove") >= 0 ? "_rollmove" : "")
                        + (Qt.application.arguments.indexOf("--movieclip") >= 0 ? "_movieclip" : "")
                        + (Qt.application.arguments.indexOf("--movieviewport") >= 0 ? "_movieviewport" : "")
                        + (Qt.application.arguments.indexOf("--regions") >= 0 ? "_regions" : "")
                        + (Qt.application.arguments.indexOf("--pluginpicker") >= 0 ? "_pluginpicker" : "")
                        + (Qt.application.arguments.indexOf("--pluginfilter") >= 0 ? "_pluginfilter" : "")
                        + (Qt.application.arguments.indexOf("--pluginchain") >= 0 ? "_pluginchain" : "") + ".png"
                root.contentItem.grabToImage(function(r) { r.saveToFile(f); Qt.quit() })
            }
        }

        // ---- automated self-test (run with --selftest) ----
        Timer {
            running: root.selfTest; interval: 600; repeat: false
            onTriggered: { console.log("SELFTEST: loading audio"); audioEngine.loadTestAudio() }
        }
        Timer {
            running: root.selfTest; interval: 5000; repeat: false
            onTriggered: { console.log("SELFTEST: pressing play"); audioEngine.togglePlay() }
        }
        Timer {
            running: root.selfTest; interval: 1000; repeat: true
            onTriggered: {
                root.probeCount++
                console.log("SELFTEST probe " + root.probeCount
                            + " | juceTicks=" + audioEngine.juceTicks
                            + " | fps=" + fpsMeter.fps
                            + " | playing=" + audioEngine.playing
                            + " | pos=" + audioEngine.positionFraction.toFixed(4)
                            + " | tracks=" + audioEngine.trackNames.length
                            + " | levelDb=" + audioEngine.outputLevelDb.toFixed(1)
                            + " | status=" + audioEngine.status)
                // Real-time ratio: how much audio time advanced per wall-clock
                // second. 1.0 == perfect playback; anything less is starvation.
                if (root.probeCount === 2) root.startPos = audioEngine.positionFraction
                if (root.probeCount >= 14) {
                    var editLen = 150.1
                    var audioSecs = (audioEngine.positionFraction - root.startPos) * editLen
                    var wallSecs = 12.0
                    console.log("SELFTEST RESULT: realtimeRatio="
                                + (audioSecs / wallSecs).toFixed(3)
                                + " (1.000 = perfect)  audioAdvanced=" + audioSecs.toFixed(2) + "s"
                                + " over " + wallSecs + "s wall")
                    Qt.quit()
                }
            }
        }

        // ================= top bar =================
        Rectangle {
            id: topBar
            width: parent.width; height: 56
            color: root.surface
            Rectangle { anchors.bottom: parent.bottom; width: parent.width; height: 1; color: root.stroke }

            Row {
                anchors.verticalCenter: parent.verticalCenter
                anchors.left: parent.left; anchors.leftMargin: 20
                spacing: 12

                Rectangle {
                    width: 26; height: 26; radius: 7; color: root.accent
                    anchors.verticalCenter: parent.verticalCenter
                    Text {
                        anchors.centerIn: parent; text: "▶"
                        color: root.onAccent; font.pixelSize: 12; font.bold: true
                    }
                }
                Text {
                    text: "SPIKE"
                    color: root.textHi; font.pixelSize: 15; font.bold: true
                    font.letterSpacing: 2
                    anchors.verticalCenter: parent.verticalCenter
                }

                // Theme toggle. Kept trivial on purpose: one bool drives every token.
                Rectangle {
                    width: 30; height: 24; radius: 6
                    anchors.verticalCenter: parent.verticalCenter
                    color: themeMa.containsMouse ? root.surfaceHi : "transparent"
                    border.color: root.stroke; border.width: 1
                    Behavior on color { ColorAnimation { duration: 120 } }
                    Text {
                        anchors.centerIn: parent
                        text: root.darkMode ? "\u263D" : "\u2600"   // moon / sun
                        color: root.textDim; font.pixelSize: 13
                    }
                    MouseArea {
                        id: themeMa
                        anchors.fill: parent
                        hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onClicked: root.darkMode = !root.darkMode
                    }
                }

            }

            // ---- centre: transport readouts, grouped as one unit ----
            Row {
                anchors.verticalCenter: parent.verticalCenter
                anchors.horizontalCenter: parent.horizontalCenter
                spacing: 10

                Rectangle {
                    width: counterRow.width + 24
                    height: 38
                    radius: 6
                    color: root.fieldBg
                    border.color: root.stroke; border.width: 1
                    anchors.verticalCenter: parent.verticalCenter

                    Row {
                        id: counterRow
                        anchors.centerIn: parent
                        spacing: 16

                        Column {
                            width: 92
                            Text { text: "BARS|BEATS"; color: root.textDim; font.pixelSize: 8; font.letterSpacing: 1 }
                            Text {
                                width: parent.width
                                text: audioEngine.barsBeats
                                color: root.textHi; font.pixelSize: 14; font.bold: true; font.family: "Menlo"
                            }
                        }
                        Rectangle { width: 1; height: 26; color: root.stroke; anchors.verticalCenter: parent.verticalCenter }
                        Column {
                            width: 88
                            Text { text: "TIME"; color: root.textDim; font.pixelSize: 8; font.letterSpacing: 1 }
                            Text {
                                width: parent.width
                                text: audioEngine.timecode
                                color: root.textHi; font.pixelSize: 14; font.bold: true; font.family: "Menlo"
                            }
                        }
                        Rectangle { width: 1; height: 26; color: root.stroke; anchors.verticalCenter: parent.verticalCenter }
                        Column {
                            width: 62
                            Text { text: "TEMPO"; color: root.textDim; font.pixelSize: 8; font.letterSpacing: 1 }
                            PtField {
                                from: 20; to: 300
                                value: audioEngine.bpm
                                decimals: 1
                                sensitivity: 0.25
                                onCommitted: (v) => audioEngine.bpm = v
                            }
                        }
                    }
                }

                // Click as an icon, sitting alongside the counter
                Rectangle {
                    width: 38; height: 38; radius: 6
                    anchors.verticalCenter: parent.verticalCenter
                    color: audioEngine.clickEnabled ? root.accent
                         : (clickMa.containsMouse ? root.fieldBgHot : root.fieldBg)
                    border.width: 1
                    border.color: audioEngine.clickEnabled ? root.accent : root.stroke
                    Behavior on color { ColorAnimation { duration: 120 } }

                    Text {
                        anchors.centerIn: parent
                        text: "\u266A"                 // metronome/click
                        color: audioEngine.clickEnabled ? root.onAccent : root.textDim
                        font.pixelSize: 17; font.bold: true
                    }
                    MouseArea {
                        id: clickMa
                        anchors.fill: parent
                        hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onClicked: audioEngine.clickEnabled = !audioEngine.clickEnabled
                    }
                }

                // Reopens the viewport after closing it — only shown once a
                // movie track actually exists, so it doesn't clutter the bar
                // for anyone not working with video.
                Rectangle {
                    width: 38; height: 38; radius: 6
                    anchors.verticalCenter: parent.verticalCenter
                    visible: root.movieTrackIndex >= 0
                    color: root.movieViewportOpen ? root.accent
                         : (viewportToggleMa.containsMouse ? root.fieldBgHot : root.fieldBg)
                    border.width: 1
                    border.color: root.movieViewportOpen ? root.accent : root.stroke
                    Behavior on color { ColorAnimation { duration: 120 } }

                    Text {
                        anchors.centerIn: parent
                        text: "🎬"           // 🎬
                        font.pixelSize: 15
                    }
                    MouseArea {
                        id: viewportToggleMa
                        anchors.fill: parent
                        hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onClicked: root.movieViewportOpen = !root.movieViewportOpen
                    }
                }
            }

            // ---- right: output level only ----
            Row {
                anchors.verticalCenter: parent.verticalCenter
                anchors.right: parent.right; anchors.rightMargin: 20
                spacing: 18

                // Real output level from Tracktion's master meter. If this moves,
                // audio IS being produced regardless of what the speakers do.
                Column {
                    spacing: 3
                    width: 188
                    Text { text: "OUTPUT LEVEL"; color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1 }
                    Row {
                        spacing: 8
                        Rectangle {
                            width: 110; height: 10; radius: 3
                            color: root.stroke
                            anchors.verticalCenter: parent.verticalCenter

                            // Smoothed fill so the bar glides instead of strobing.
                            Rectangle {
                                id: levelFill
                                // map -60..0 dB onto the bar
                                property real target: Math.max(0, Math.min(1, (audioEngine.outputLevelDb + 60) / 60))
                                width: parent.width * target
                                height: parent.height; radius: 3
                                color: audioEngine.outputLevelDb > -1 ? root.statusBad
                                     : audioEngine.outputLevelDb > -12 ? root.statusWarn : root.statusOk
                                Behavior on width { NumberAnimation { duration: 70; easing.type: Easing.OutQuad } }
                            }
                        }
                        Text {
                            // Fixed width + right-aligned + monospaced: the number
                            // changes without anything else shifting.
                            width: 62
                            horizontalAlignment: Text.AlignRight
                            text: audioEngine.outputLevelDb <= -99 ? "  --.- dB"
                                  : audioEngine.outputLevelDb.toFixed(1) + " dB"
                            color: audioEngine.outputLevelDb <= -99 ? root.textDim : root.textHi
                            font.pixelSize: 11; font.bold: true
                            font.family: "Menlo"
                            anchors.verticalCenter: parent.verticalCenter
                        }
                    }
                }
            }
        }

        // Measures real compositor throughput while audio runs.
        Item {
            id: fpsMeter
            property int fps: 0
            property int frames: 0
            NumberAnimation on rotation {
                from: 0; to: 360; duration: 1000; loops: Animation.Infinite
            }
            onRotationChanged: frames++
            Timer {
                interval: 1000; running: true; repeat: true
                onTriggered: { fpsMeter.fps = fpsMeter.frames; fpsMeter.frames = 0 }
            }
        }

        // ================= track lanes =================
        //
        // Pro Tools-style numeric field: a plain text readout.
        //   single click  -> nothing
        //   click + drag  -> scrub the value (vertical)
        //   double click  -> type a value in
        component PtField: Rectangle {
            id: fld
            property real value: 0
            property real from: -60
            property real to: 6
            property real sensitivity: 0.25   // units per pixel dragged
            property int decimals: 1
            property string suffix: ""
            property bool editing: false
            // Volume is a vertical fader, pan is a horizontal one — the gesture and
            // the readout should match the parameter, not one generic drag.
            property bool horizontal: false
            signal committed (real v)

            width: 64; height: 19
            radius: 3
            color: editing ? root.fieldBg : (drag.pressed ? root.fieldBgHot : root.fieldBg)
            border.width: 1
            border.color: editing ? root.accent : (hov.hovered ? root.textDim : root.stroke)

            function clamp (v) { return Math.max(fld.from, Math.min(fld.to, v)) }
            function commitTyped() {
                var v = parseFloat(input.text.replace(",", "."))
                if (!isNaN(v)) { fld.value = clamp(v); fld.committed(fld.value) }
                fld.editing = false
            }

            HoverHandler { id: hov }

            Text {
                anchors.fill: parent; anchors.margins: 2
                visible: !fld.editing
                text: fld.value.toFixed(fld.decimals) + fld.suffix
                color: root.textHi
                font.pixelSize: 11; font.family: "Menlo"
                horizontalAlignment: Text.AlignHCenter
                verticalAlignment: Text.AlignVCenter
            }

            TextInput {
                id: input
                objectName: "ptFieldInput"     // how root.typing recognises us
                anchors.fill: parent; anchors.margins: 2
                visible: fld.editing
                color: root.textHi
                font.pixelSize: 11; font.family: "Menlo"
                horizontalAlignment: Text.AlignHCenter
                verticalAlignment: Text.AlignVCenter
                selectByMouse: true
                onAccepted: fld.commitTyped()
                Keys.onEscapePressed: fld.editing = false
                onActiveFocusChanged: if (!activeFocus && fld.editing) fld.commitTyped()
            }

            MouseArea {
                id: drag
                anchors.fill: parent
                enabled: !fld.editing
                cursorShape: fld.horizontal ? Qt.SizeHorCursor : Qt.SizeVerCursor
                property real pressX: 0
                property real pressY: 0
                property real pressVal: 0

                // preventStealing is the whole fix for "dragging scrolls the list":
                // the ListView is a Flickable, and without this it grabs the vertical
                // drag away from us the moment the pointer moves.
                preventStealing: true

                onPressed: (e) => { pressX = e.x; pressY = e.y; pressVal = fld.value }
                onPositionChanged: (e) => {
                    if (!pressed) return
                    // Vertical: up = more. Horizontal: right = more.
                    var delta = fld.horizontal ? (e.x - pressX) : (pressY - e.y)
                    fld.value = fld.clamp(pressVal + delta * fld.sensitivity)
                    fld.committed(fld.value)
                }
                onDoubleClicked: {
                    input.text = fld.value.toFixed(fld.decimals)
                    fld.editing = true
                    input.selectAll()
                    input.forceActiveFocus()
                }
                // deliberately no onClicked — a single click must do nothing
            }

            // ---- range indicator, shown only while dragging ----
            // Without this you can't tell where the limits are; Pro Tools shows a
            // fader while you drag so you can see how much travel is left. The
            // fader's orientation follows the parameter's.
            Rectangle {
                id: dragHint
                visible: drag.pressed
                z: 200
                width:  fld.horizontal ? 138 : 36
                height: fld.horizontal ? 30  : 74
                // right-aligned when horizontal so a wide popup stays inside the panel
                x: fld.horizontal ? fld.width - width : (fld.width - width) / 2
                y: fld.height + 5
                radius: 5
                color: root.surfaceHi
                border.color: root.accent; border.width: 1

                readonly property real frac: (fld.value - fld.from) / (fld.to - fld.from)

                // ----- horizontal fader: pan -----
                Item {
                    anchors.fill: parent
                    visible: fld.horizontal

                    Text {
                        anchors { left: parent.left; leftMargin: 7; verticalCenter: parent.verticalCenter }
                        text: "L"; color: root.textDim; font.pixelSize: 9; font.family: "Menlo"
                    }
                    Text {
                        anchors { right: parent.right; rightMargin: 7; verticalCenter: parent.verticalCenter }
                        text: "R"; color: root.textDim; font.pixelSize: 9; font.family: "Menlo"
                    }
                    Rectangle {
                        anchors.centerIn: parent
                        width: parent.width - 36; height: 4; radius: 2
                        color: root.stroke

                        Rectangle {   // centre detent
                            x: parent.width / 2 - 1; y: -3
                            width: 2; height: 10
                            color: root.textDim; opacity: 0.6
                        }
                        Rectangle {   // handle
                            x: parent.width * dragHint.frac - width / 2
                            y: -5; width: 4; height: 14; radius: 2
                            color: root.accent
                        }
                    }
                }

                // ----- vertical fader: volume -----
                Item {
                    anchors.fill: parent
                    visible: !fld.horizontal

                    Text {
                        anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: 3 }
                        text: fld.to.toFixed(0)
                        color: root.textDim; font.pixelSize: 8; font.family: "Menlo"
                    }
                    Text {
                        anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom; bottomMargin: 3 }
                        text: fld.from.toFixed(0)
                        color: root.textDim; font.pixelSize: 8; font.family: "Menlo"
                    }
                    Rectangle {
                        anchors.centerIn: parent
                        width: 4; height: parent.height - 28; radius: 2
                        color: root.stroke

                        Rectangle {   // fill grows upward from the bottom
                            anchors.bottom: parent.bottom
                            width: parent.width
                            height: parent.height * dragHint.frac
                            radius: 2; color: root.accent
                        }
                        Rectangle {   // handle
                            x: -5
                            y: parent.height * (1 - dragHint.frac) - height / 2
                            width: 14; height: 4; radius: 2
                            color: root.accent
                        }
                    }
                }
            }
        }

        // ================= two regions: track list | track content =================
        // Structured like the Claude app's chat-list vs chat-content: two continuous
        // regions with one divider between them, NOT two floating cards.
        Item {
            id: lanesArea
            anchors { top: topBar.bottom; left: parent.left; right: movieViewport.left; bottom: devicePanel.top }

            // Entrance transition: the workspace eases down into place as the start
            // screen lifts away, so picking a track type feels like a move rather
            // than a hard cut.
            readonly property bool populated: audioEngine.tracks.length > 0
            opacity: populated ? 1 : 0
            property real slideY: populated ? 0 : -24
            transform: Translate { y: lanesArea.slideY }
            Behavior on opacity { NumberAnimation { duration: 260; easing.type: Easing.OutCubic } }
            Behavior on slideY  { NumberAnimation { duration: 300; easing.type: Easing.OutCubic } }

            readonly property int headerWidth: 380

            // User-controlled zoom — Cmd+scroll and the zoom slider scale this.
            property real pxPerSecond: 80
            // Horizontal scroll offset in pixels — Shift+scroll moves this.
            property real xOffset: 0
            readonly property int rowHeight: 104
            readonly property int rulerHeight: 28

            // Zoom limits. Without these you can zoom until the maths breaks down.
            readonly property real minPxPerSecond: 2      // ~whole song on screen
            readonly property real maxPxPerSecond: 600    // ~fine sample-level nudging

            // ---- musical grid, one source of truth for ruler + lines + snapping ----
            readonly property real beatsPerBar: 4
            readonly property real secPerBeat: 60.0 / Math.max(1, audioEngine.bpm)
            readonly property real barSec: secPerBeat * beatsPerBar
            readonly property real barPx: barSec * pxPerSecond

            // Grid subdivision adapts to zoom: fine when zoomed in, coarse when out.
            // Pick the finest division that still leaves a readable gap on screen.
            readonly property real gridBeats: {
                var candidates = [0.125, 0.25, 0.5, 1, 2, 4, 8, 16, 32, 64]  // 1/32 note .. 16 bars
                for (var i = 0; i < candidates.length; ++i)
                    if (candidates[i] * secPerBeat * pxPerSecond >= 14)
                        return candidates[i]
                return candidates[candidates.length - 1]
            }
            readonly property real gridSec: gridBeats * secPerBeat

            // Human-readable name for the current division, for the grid button.
            readonly property string gridLabel: {
                if (gridBeats >= beatsPerBar) return (gridBeats / beatsPerBar) + " bar"
                return "1/" + Math.round(beatsPerBar / gridBeats)
            }

            // Label every Nth bar so the numbers never collide as you zoom out.
            readonly property int barLabelEvery: {
                var steps = [1, 2, 4, 8, 16, 32, 64, 128]
                for (var i = 0; i < steps.length; ++i)
                    if (barPx * steps[i] >= 58)
                        return steps[i]
                return 128
            }

            // ---- timecode/frame grid, for the non-musical (visual-only) parts of
            // the ruler — same adaptive-subdivision idea as gridBeats/barLabelEvery
            // above, just keyed on frames/seconds instead of beats/bars. ----
            readonly property real frameSec: 1.0 / Math.max(1, audioEngine.frameRate)

            // Finest tick spacing that still leaves a readable gap on screen:
            // frame-multiples first (so zooming in far enough gets true
            // per-frame ticks, the DaVinci-style view), then whole seconds and
            // minutes once frames would be illegibly dense.
            readonly property real timecodeStepSec: {
                var fr = Math.max(1, audioEngine.frameRate)
                var candidates = [1, 2, 5, 10, 15, 30, 60].map(function (f) { return f / fr })
                    .concat([1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1800, 3600])
                candidates.sort(function (a, b) { return a - b })
                for (var i = 0; i < candidates.length; ++i)
                    if (candidates[i] * pxPerSecond >= 14)
                        return candidates[i]
                return candidates[candidates.length - 1]
            }

            // Label every Nth timecode tick — timecode text (HH:MM:SS:FF) is
            // wider than a bar number, so it needs a bigger minimum gap.
            readonly property int timecodeLabelEvery: {
                var steps = [1, 2, 5, 10, 20, 50, 100]
                for (var i = 0; i < steps.length; ++i)
                    if (timecodeStepSec * pxPerSecond * steps[i] >= 74)
                        return steps[i]
                return 100
            }

            function formatTimecode (sec) {
                var fr = Math.max(1, Math.round(audioEngine.frameRate))
                var totalFrames = Math.round(Math.max(0, sec) * fr)
                var ff = totalFrames % fr
                var totalSec = Math.floor(totalFrames / fr)
                var ss = totalSec % 60
                var mm = Math.floor(totalSec / 60) % 60
                var hh = Math.floor(totalSec / 3600)
                function pad (n, w) { var s = String(n); while (s.length < w) s = "0" + s; return s }
                return pad(hh, 2) + ":" + pad(mm, 2) + ":" + pad(ss, 2) + ":" + pad(ff, 2)
            }

            // Snap a time to the current grid. Inside a musical region that's
            // the bars/beats grid, same as always; outside one it's the
            // timecode/frame grid instead — snapping to frames rather than
            // silently ignoring the visual-only part of the timeline.
            function snap (sec) {
                if (!root.snapEnabled)
                    return Math.max(0, sec)
                var isMusicalHere = audioEngine.isMusical(Math.max(0, sec))
                var step = isMusicalHere ? gridSec : timecodeStepSec
                if (step <= 0)
                    return Math.max(0, sec)
                return Math.max(0, Math.round(sec / step) * step)
            }

            function setZoom (pps, anchorX) {
                var clamped = Math.max(minPxPerSecond, Math.min(maxPxPerSecond, pps))
                var t = (anchorX + xOffset) / pxPerSecond      // time under the anchor
                pxPerSecond = clamped
                xOffset = Math.max(0, t * clamped - anchorX)   // keep that time put
            }

            // Which track lane is at this y (in lanesArea coords)? -1 = past the end,
            // which the drop logic treats as "make a new track".
            function trackIndexAtY (y) {
                var i = Math.floor((y - rulerHeight + lanes.contentY) / rowHeight)
                return (i >= 0 && i < audioEngine.tracks.length) ? i : -1
            }

            Rectangle {                       // region 1: the track list
                id: headerRegion
                anchors { left: parent.left; top: parent.top; bottom: parent.bottom }
                width: lanesArea.headerWidth
                color: root.surface
                Behavior on color { ColorAnimation { duration: 180 } }
            }
            Rectangle {                       // the divider
                id: regionDivider
                anchors { left: headerRegion.right; top: parent.top; bottom: parent.bottom }
                width: 1
                color: root.stroke
            }
            Rectangle {                       // region 2: track content / timeline
                id: timelineRegion
                anchors { left: regionDivider.right; right: parent.right; top: parent.top; bottom: parent.bottom }
                color: root.timeline
                Behavior on color { ColorAnimation { duration: 180 } }
            }

            // ---- playhead: one line across the whole timeline, not per-row ----
            Item {
                anchors.fill: timelineRegion
                clip: true
                z: 50
                visible: audioEngine.tracks.length > 0   // no playhead on the start screen

                Rectangle {
                    x: audioEngine.positionSeconds * lanesArea.pxPerSecond - lanesArea.xOffset
                    width: 1
                    anchors { top: parent.top; bottom: parent.bottom }
                    color: root.accent

                    Rectangle {          // head marker at the top
                        y: 0
                        x: -4
                        width: 9; height: 7
                        color: root.accent
                    }
                }
            }

            // ================= ruler: bar numbers, adapts to zoom =================
            Rectangle {
                id: rulerStrip
                anchors { left: regionDivider.right; right: parent.right; top: parent.top }
                height: lanesArea.rulerHeight
                color: root.surface
                clip: true
                z: 20
                visible: audioEngine.tracks.length > 0   // nothing to rule yet

                Rectangle {   // baseline
                    anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                    height: 1; color: root.stroke
                }

                // bar ticks + numbers — musical regions only. Gated per-bar on
                // that bar's OWN start time, not the whole ruler at once, so a
                // musical region surrounded by visual-only footage really does
                // show bars only where it applies (the timecode Repeater just
                // below fills in everywhere else). Granularity is one bar: a
                // region boundary that doesn't land on a bar line switches at
                // the nearest bar rather than mid-bar — the boundary marker
                // below makes the real edge visible regardless.
                Repeater {
                    model: Math.ceil(rulerStrip.width / Math.max(1, lanesArea.barPx)) + 2
                    delegate: Item {
                        required property int index
                        // first visible bar index, so we only draw what's on screen
                        readonly property int barNo: Math.floor(lanesArea.xOffset / Math.max(1, lanesArea.barPx)) + index
                        x: barNo * lanesArea.barPx - lanesArea.xOffset
                        y: 0
                        width: lanesArea.barPx
                        height: rulerStrip.height
                        visible: barNo >= 0 && audioEngine.isMusical(barNo * lanesArea.barSec)

                        readonly property bool labelled: (barNo % lanesArea.barLabelEvery) === 0

                        Rectangle {   // bar line
                            x: 0; y: labelled ? 0 : rulerStrip.height * 0.55
                            width: 1
                            height: labelled ? rulerStrip.height : rulerStrip.height * 0.45
                            color: root.stroke
                        }
                        Text {
                            visible: labelled
                            x: 4; y: 3
                            text: barNo + 1              // bars are 1-based on screen
                            color: root.textDim
                            font.pixelSize: 10; font.family: "Menlo"
                        }

                        // subdivision ticks, only when the grid is coarser than a bar
                        Repeater {
                            model: lanesArea.gridBeats < lanesArea.beatsPerBar
                                   ? Math.round(lanesArea.beatsPerBar / lanesArea.gridBeats) : 0
                            delegate: Rectangle {
                                required property int index
                                visible: index > 0
                                x: index * (lanesArea.gridSec * lanesArea.pxPerSecond)
                                y: rulerStrip.height * 0.72
                                width: 1; height: rulerStrip.height * 0.28
                                color: root.stroke; opacity: 0.7
                            }
                        }
                    }
                }

                // timecode/frame ticks — the visual-only (non-musical) stretches
                // of the ruler. Same "one delegate per tick, hide what's not on
                // screen" shape as the bar Repeater above, just time-indexed
                // instead of bar-indexed since there's no bar concept out here.
                Repeater {
                    model: Math.ceil(rulerStrip.width / Math.max(1, lanesArea.timecodeStepSec * lanesArea.pxPerSecond)) + 2
                    delegate: Item {
                        required property int index
                        readonly property real stepPx: Math.max(1, lanesArea.timecodeStepSec * lanesArea.pxPerSecond)
                        readonly property int  tickNo: Math.floor(lanesArea.xOffset / stepPx) + index
                        readonly property real timeSec: tickNo * lanesArea.timecodeStepSec
                        readonly property bool labelled: (tickNo % lanesArea.timecodeLabelEvery) === 0

                        x: timeSec * lanesArea.pxPerSecond - lanesArea.xOffset
                        y: 0
                        width: stepPx
                        height: rulerStrip.height
                        visible: timeSec >= 0 && !audioEngine.isMusical(timeSec)

                        Rectangle {   // tick
                            x: 0; y: labelled ? 0 : rulerStrip.height * 0.55
                            width: 1
                            height: labelled ? rulerStrip.height : rulerStrip.height * 0.45
                            color: root.textDim
                        }
                        Text {
                            visible: labelled
                            x: 4; y: 3
                            text: lanesArea.formatTimecode(timeSec)
                            color: root.textDim
                            font.pixelSize: 9; font.family: "Menlo"
                        }
                    }
                }

                // Region boundary markers — an explicit edge for every marked
                // musical region, independent of tick alignment (which switches
                // at bar/tick granularity and can land a bar or so off the real
                // boundary). This is the one precise, always-visible cue for
                // exactly where a region starts and ends.
                Repeater {
                    model: audioEngine.musicalRegions
                    delegate: Item {
                        required property var modelData
                        readonly property real startX: modelData.start * lanesArea.pxPerSecond - lanesArea.xOffset
                        readonly property real endX: modelData.end * lanesArea.pxPerSecond - lanesArea.xOffset

                        Rectangle {   // start edge
                            x: startX; y: 0; width: 2; height: rulerStrip.height
                            color: root.accent; visible: startX > -2 && startX < rulerStrip.width
                        }
                        Rectangle {   // end edge
                            x: endX - 2; y: 0; width: 2; height: rulerStrip.height
                            color: root.accent; visible: endX > -2 && endX < rulerStrip.width
                        }
                        Text {   // a small musical-note glyph at the region's start
                            visible: startX > -20 && startX < rulerStrip.width
                            x: startX + 4; y: rulerStrip.height - 12
                            text: "♪"
                            color: root.accent
                            font.pixelSize: 10
                        }
                    }
                }

                // Clicking the ruler always sets the playhead — consistent wherever
                // you click, including over a clip (clips swallow clicks in the lane).
                MouseArea {
                    anchors.fill: parent
                    z: 5
                    cursorShape: Qt.PointingHandCursor
                    onPressed: (mouse) => {
                        var sec = (mouse.x + lanesArea.xOffset) / lanesArea.pxPerSecond
                        audioEngine.seekSeconds(lanesArea.snap(sec))
                    }
                    onPositionChanged: (mouse) => {      // scrub while dragging
                        if (!pressed) return
                        var sec = (mouse.x + lanesArea.xOffset) / lanesArea.pxPerSecond
                        audioEngine.seekSeconds(lanesArea.snap(sec))
                    }
                }

                // ---- floating controls: grid toggle + zoom, inside the content ----
                Row {
                    anchors { right: parent.right; rightMargin: 10; verticalCenter: parent.verticalCenter }
                    spacing: 8
                    z: 30

                    Rectangle {   // grid on/off — drawn icon, not a word
                        width: 50; height: 20; radius: 4
                        color: root.snapEnabled ? root.accent
                             : (gridMa.containsMouse ? root.fieldBgHot : root.fieldBg)
                        border.width: 1
                        border.color: root.snapEnabled ? root.accent : root.stroke
                        Behavior on color { ColorAnimation { duration: 120 } }

                        Row {
                            anchors.centerIn: parent
                            spacing: 4

                            // 3x3 grid glyph, drawn so it stays crisp at any DPI
                            Item {
                                width: 11; height: 11
                                anchors.verticalCenter: parent.verticalCenter
                                property color ink: root.snapEnabled ? root.onAccent : root.textDim
                                Repeater {          // vertical lines
                                    model: 4
                                    Rectangle {
                                        required property int index
                                        x: index * 3.3; y: 0; width: 1; height: 11
                                        color: parent.ink
                                        opacity: (index === 0 || index === 3) ? 0.95 : 0.5
                                    }
                                }
                                Repeater {          // horizontal lines
                                    model: 4
                                    Rectangle {
                                        required property int index
                                        x: 0; y: index * 3.3; width: 11; height: 1
                                        color: parent.ink
                                        opacity: (index === 0 || index === 3) ? 0.95 : 0.5
                                    }
                                }
                            }

                            Text {   // the active division, still worth knowing
                                anchors.verticalCenter: parent.verticalCenter
                                text: root.snapEnabled ? lanesArea.gridLabel : "off"
                                color: root.snapEnabled ? root.onAccent : root.textDim
                                font.pixelSize: 8; font.bold: true; font.family: "Menlo"
                            }
                        }
                        MouseArea {
                            id: gridMa
                            anchors.fill: parent
                            hoverEnabled: true
                            cursorShape: Qt.PointingHandCursor
                            onClicked: root.snapEnabled = !root.snapEnabled
                        }
                    }

                    // zoom slider — log scale, so the feel is even across the range
                    Item {
                        width: 108; height: 20
                        anchors.verticalCenter: parent.verticalCenter

                        readonly property real minL: Math.log(lanesArea.minPxPerSecond)
                        readonly property real maxL: Math.log(lanesArea.maxPxPerSecond)
                        readonly property real frac:
                            (Math.log(lanesArea.pxPerSecond) - minL) / (maxL - minL)

                        Rectangle {
                            anchors.verticalCenter: parent.verticalCenter
                            width: parent.width; height: 4; radius: 2
                            color: root.stroke
                            Rectangle {
                                width: parent.width * Math.max(0, Math.min(1, parent.parent.frac))
                                height: parent.height; radius: 2; color: root.accent
                            }
                        }
                        Rectangle {   // handle
                            x: (parent.width - width) * Math.max(0, Math.min(1, parent.frac))
                            anchors.verticalCenter: parent.verticalCenter
                            width: 10; height: 14; radius: 3
                            color: zoomMa.pressed ? root.accent : root.textHi
                            border.color: root.stroke; border.width: 1
                        }
                        MouseArea {
                            id: zoomMa
                            anchors.fill: parent
                            cursorShape: Qt.PointingHandCursor
                            preventStealing: true
                            function applyAt (mx) {
                                var f = Math.max(0, Math.min(1, mx / parent.width))
                                var pps = Math.exp(parent.minL + f * (parent.maxL - parent.minL))
                                // zoom around the centre of the visible timeline
                                lanesArea.setZoom(pps, rulerStrip.width / 2)
                            }
                            onPressed: (e) => applyAt(e.x)
                            onPositionChanged: (e) => { if (pressed) applyAt(e.x) }
                        }
                    }
                }
            }

        ListView {
            id: lanes
            anchors { top: rulerStrip.bottom; left: parent.left; right: parent.right; bottom: parent.bottom }
            spacing: 0
            clip: true
            model: audioEngine.tracks

            // A WheelHandler listens to ONE axis only — `orientation` is a single
            // enum (Qt::Orientation), not a flags value, and it defaults to
            // Qt.Vertical. macOS turns Shift+wheel into a HORIZONTAL wheel event,
            // so with only a vertical handler onWheel never fired at all and
            // shift+scroll did nothing. Hence two handlers sharing one function.
            function handleWheel (event) {
                // Devices report scrolling two different ways:
                //   trackpad   -> pixelDelta (high-resolution; angleDelta often 0)
                //   mouse wheel-> angleDelta (1/8 degree units; pixelDelta 0)
                var px = event.pixelDelta
                var an = event.angleDelta
                var usePixels = (px.x !== 0 || px.y !== 0)
                var dx = usePixels ? px.x : an.x / 2
                var dy = usePixels ? px.y : an.y / 2

                if (root.debugWheel)
                    console.log("WHEEL pixel=(" + px.x + "," + px.y + ")"
                                + " angle=(" + an.x + "," + an.y + ")"
                                + " mods=" + event.modifiers
                                + " -> d=(" + dx.toFixed(1) + "," + dy.toFixed(1) + ")")

                // Cmd on macOS maps to Qt.ControlModifier
                if (event.modifiers & Qt.ControlModifier) {
                    var amount = (dy !== 0 ? dy : dx)
                    if (amount === 0) return
                    var factor = amount > 0 ? 1.15 : (1 / 1.15)
                    var newPps = Math.max(10, Math.min(3000, lanesArea.pxPerSecond * factor))
                    var mouseX = Math.max(0, event.x - lanesArea.headerWidth)
                    var timeAtCursor = (mouseX + lanesArea.xOffset) / lanesArea.pxPerSecond
                    lanesArea.pxPerSecond = newPps
                    lanesArea.xOffset = Math.max(0, timeAtCursor * newPps - mouseX)
                    event.accepted = true
                    return
                }

                // Horizontal scroll: either a real horizontal wheel/swipe, or
                // Shift+vertical (which macOS may or may not have already flipped).
                if ((event.modifiers & Qt.ShiftModifier) || Math.abs(dx) > Math.abs(dy)) {
                    var h = Math.abs(dx) > Math.abs(dy) ? dx : dy
                    if (h === 0) return
                    lanesArea.xOffset = Math.max(0, lanesArea.xOffset - h)
                    event.accepted = true
                }
                // Plain vertical: don't accept → Flickable scrolls the track list.
            }

            WheelHandler {
                orientation: Qt.Vertical
                onWheel: (event) => lanes.handleWheel(event)
            }
            WheelHandler {
                orientation: Qt.Horizontal
                onWheel: (event) => lanes.handleWheel(event)
            }

            delegate: Item {
                id: laneItem
                required property var modelData
                required property int index
                readonly property int trackIndex: index
                property color trackColour: [ "#5b9bd5", "#ed7d31", "#70ad47", "#9e6bd8" ][index % 4]

                width: lanes.width
                height: 104

                // ---- track header: FIXED width, like a DAW ----
                Item {
                    id: header
                    width: lanesArea.headerWidth
                    height: parent.height

                    Rectangle {   // hover/selection wash only — no card border
                        anchors.fill: parent
                        color: root.trackSelected(laneItem.trackIndex)
                                   ? Qt.rgba(laneItem.trackColour.r, laneItem.trackColour.g,
                                             laneItem.trackColour.b, 0.20)
                             : hover.hovered ? root.surfaceHi : "transparent"
                        Behavior on color { ColorAnimation { duration: 130 } }
                    }

                    // Selection + drag-to-reorder. Declared before the controls so
                    // the vol/pan fields and fx slots keep receiving their clicks;
                    // this only catches presses on empty header space.
                    MouseArea {
                        id: headerMa
                        anchors.fill: parent
                        preventStealing: true
                        cursorShape: didDrag ? Qt.ClosedHandCursor : Qt.ArrowCursor

                        property real pressY: 0
                        property bool didDrag: false

                        onPressed: (e) => {
                            pressY = mapToItem(lanesArea, e.x, e.y).y
                            didDrag = false
                        }
                        onPositionChanged: (e) => {
                            if (!pressed) return
                            var y = mapToItem(lanesArea, e.x, e.y).y
                            if (!didDrag && Math.abs(y - pressY) < 6) return

                            if (!didDrag) {
                                didDrag = true
                                // A grouped track always drags its whole group,
                                // regardless of which member you grab — that's
                                // the point of grouping. Otherwise, dragging a
                                // track outside the current selection makes it
                                // the selection first.
                                var members = audioEngine.groupMembersOf(laneItem.trackIndex)
                                if (members.length > 1)
                                    root.selectedTracks = members
                                else if (!root.trackSelected(laneItem.trackIndex))
                                    root.selectTrack(laneItem.trackIndex, false)
                                root.trackDragActive = true
                                root.trackDragFrom = laneItem.trackIndex
                            }

                            var t = lanesArea.trackIndexAtY(y)
                            root.trackDragTo = (t >= 0) ? t : audioEngine.tracks.length - 1
                        }
                        onReleased: (e) => {
                            if (!didDrag) {
                                var members = audioEngine.groupMembersOf(laneItem.trackIndex)
                                if (members.length > 1 && (e.modifiers & Qt.ShiftModifier) === 0)
                                    root.selectedTracks = members
                                else
                                    root.selectTrack(laneItem.trackIndex,
                                                     (e.modifiers & Qt.ShiftModifier) !== 0)
                            } else if (root.trackDragTo !== root.trackDragFrom
                                       && root.trackDragTo >= 0) {
                                // Every selected track shifts by the same
                                // amount the dragged one did.
                                var moved = audioEngine.moveTracksBy(
                                                root.selectedTracks,
                                                root.trackDragTo - root.trackDragFrom)
                                if (moved.length > 0)
                                    root.selectedTracks = moved   // after the model reset
                            }
                            root.trackDragActive = false
                            didDrag = false
                        }
                    }
                    Rectangle {   // row separator
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                        height: 1; color: root.stroke
                    }

                    HoverHandler { id: hover }

                    Rectangle {   // colour stripe — widens when the track is selected
                        width: root.trackSelected(laneItem.trackIndex) ? 7 : 4
                        radius: 2
                        anchors { left: parent.left; top: parent.top; bottom: parent.bottom; margins: 8 }
                        color: trackColour
                        Behavior on width { NumberAnimation { duration: 110 } }
                    }

                    Column {
                        anchors { left: parent.left; leftMargin: 22; top: parent.top; topMargin: 10 }
                        spacing: 2

                        // Track name: double-click to rename in place, same
                        // toggle pattern as the group label.
                        Item {
                            width: nameEdit2.visible ? 130 : nameText.implicitWidth
                            height: 16
                            Text {
                                id: nameText
                                anchors.fill: parent
                                visible: !nameEdit2.visible
                                text: modelData.name
                                color: root.textHi; font.pixelSize: 13; font.bold: true
                                elide: Text.ElideRight
                                MouseArea {
                                    anchors.fill: parent
                                    cursorShape: Qt.IBeamCursor
                                    onDoubleClicked: {
                                        nameEdit2.text = modelData.name
                                        nameEdit2.visible = true
                                        nameEdit2.forceActiveFocus()
                                        nameEdit2.selectAll()
                                    }
                                }
                            }
                            TextInput {
                                id: nameEdit2
                                anchors.fill: parent
                                visible: false
                                color: root.textHi
                                font.pixelSize: 13; font.bold: true
                                selectByMouse: true
                                onAccepted: {
                                    if (text.trim().length > 0)
                                        audioEngine.setTrackName(laneItem.trackIndex, text.trim())
                                    visible = false
                                }
                                Keys.onEscapePressed: visible = false
                                onActiveFocusChanged: if (!activeFocus) visible = false
                            }
                        }

                        Text {
                            text: modelData.kind === "midi"
                                  ? (modelData.instrument !== "" ? modelData.instrument : "midi track")
                                  : modelData.kind === "movie"
                                  ? "movie track (reference)"
                                  : "audio track"
                            color: modelData.kind === "midi" ? root.accent
                                 : modelData.kind === "movie" ? root.accent : root.textDim
                            font.pixelSize: 9
                            font.bold: modelData.kind === "midi" || modelData.kind === "movie"
                        }
                    }

                    // vol / pan as Pro Tools text fields
                    Row {
                        anchors { right: parent.right; rightMargin: 12; top: parent.top; topMargin: 10 }
                        spacing: 10

                        Column {
                            spacing: 2
                            Text { text: "VOL"; color: root.textDim; font.pixelSize: 8; font.letterSpacing: 1 }
                            PtField {
                                from: -60; to: 6; value: 0; decimals: 1; suffix: ""
                                sensitivity: 0.3
                                onCommitted: (v) => audioEngine.setTrackVolume(index, v)
                            }
                        }
                        Column {
                            spacing: 2
                            Text { text: "PAN"; color: root.textDim; font.pixelSize: 8; font.letterSpacing: 1 }
                            PtField {
                                from: -100; to: 100; value: 0; decimals: 0
                                horizontal: true
                                sensitivity: 0.6
                                onCommitted: (v) => audioEngine.setTrackPan(index, v / 100.0)
                            }
                        }
                    }

                    // FX chain slots
                    Row {
                        anchors { left: parent.left; leftMargin: 22; bottom: parent.bottom; bottomMargin: 10 }
                        spacing: 5
                        Repeater {
                            model: 3
                            Rectangle {
                                width: 78; height: 24; radius: 5
                                color: "transparent"
                                border.color: root.stroke; border.width: 1
                                Text {
                                    anchors.centerIn: parent; text: "+ fx"
                                    color: root.textDim; font.pixelSize: 10
                                }
                            }
                        }
                    }
                }

                // ---- track content lane: where clips will be drawn later ----
                Item {
                    anchors { left: header.right; leftMargin: 1; right: parent.right }
                    height: parent.height
                    clip: true

                    Rectangle {   // row separator, aligned with the header's
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                        height: 1; color: root.stroke
                    }

                    // Bar grid — lines at real bar boundaries based on BPM.
                    Item {
                        anchors.fill: parent
                        clip: true

                        // Lines are drawn at the CURRENT grid division, so they get
                        // finer as you zoom in; bar boundaries stay stronger.
                        readonly property real stepPx: Math.max(1, lanesArea.gridSec * lanesArea.pxPerSecond)
                        readonly property int  firstStep: Math.floor(lanesArea.xOffset / stepPx)
                        readonly property int  stepCount: Math.ceil(width / stepPx) + 2

                        Repeater {
                            model: parent.stepCount
                            Rectangle {
                                required property int index
                                readonly property int stepNo: parent.firstStep + index
                                readonly property real timeSec: stepNo * lanesArea.gridSec
                                // is this step exactly on a bar line?
                                readonly property bool onBar:
                                    Math.abs(timeSec / lanesArea.barSec - Math.round(timeSec / lanesArea.barSec)) < 0.001

                                x: stepNo * parent.stepPx - lanesArea.xOffset
                                y: 0; width: 1; height: parent.height
                                color: root.stroke
                                opacity: onBar ? 0.85 : 0.35
                                // Musical (BPM) grid only draws where a musical
                                // region actually says so — a bar/beat grid
                                // running through visual-only footage would be
                                // showing structure that isn't there.
                                visible: audioEngine.isMusical(timeSec)
                            }
                        }
                    }

                    // Empty lane space: a click moves the playhead, a drag paints
                    // a time selection across however many tracks you pull over.
                    MouseArea {
                        anchors.fill: parent
                        z: 0
                        preventStealing: true

                        property real pressSceneX: 0
                        property real pressSceneY: 0
                        property bool didDrag: false

                        function timeAt (sceneX, bypass) {
                            var sec = Math.max(0, (sceneX - lanesArea.headerWidth - 1
                                                   + lanesArea.xOffset) / lanesArea.pxPerSecond)
                            return bypass ? sec : lanesArea.snap(sec)
                        }

                        onPressed: (e) => {
                            var p = mapToItem(lanesArea, e.x, e.y)
                            pressSceneX = p.x
                            pressSceneY = p.y
                            didDrag = false
                        }

                        onPositionChanged: (e) => {
                            if (!pressed) return
                            var p = mapToItem(lanesArea, e.x, e.y)
                            if (!didDrag && Math.abs(p.x - pressSceneX) < 4
                                         && Math.abs(p.y - pressSceneY) < 4)
                                return

                            var bypass = (e.modifiers & (Qt.ControlModifier | Qt.MetaModifier)) !== 0

                            if (!didDrag) {
                                didDrag = true
                                root.clearSelection()
                                root.rangeTrackA = laneItem.trackIndex
                                root.rangeStartSec = timeAt(pressSceneX, bypass)
                                root.rangeDragging = true
                                root.rangeValid = true
                            }

                            root.rangeEndSec = timeAt(p.x, bypass)
                            // Dragging past the last track clamps to it rather
                            // than selecting nothing.
                            var t = lanesArea.trackIndexAtY(p.y)
                            root.rangeTrackB = (t >= 0) ? t : audioEngine.tracks.length - 1
                        }

                        onDoubleClicked: (e) => {
                            if (modelData.kind !== "midi") return
                            var p = mapToItem(lanesArea, e.x, e.y)
                            var sec = lanesArea.snap(Math.max(0, (p.x - lanesArea.headerWidth - 1
                                                    + lanesArea.xOffset) / lanesArea.pxPerSecond))
                            // One bar, so a new clip lines up with the grid.
                            audioEngine.addMidiClip(laneItem.trackIndex, sec, lanesArea.barSec)
                        }

                        onReleased: (e) => {
                            if (didDrag) {
                                root.rangeDragging = false
                                didDrag = false
                                return
                            }
                            // A plain click just drops the selection. Moving the
                            // playhead is the ruler's job — clicking in the grid
                            // used to move it, which fought with selecting things.
                            if ((e.modifiers & Qt.ShiftModifier) === 0) {
                                root.clearSelection()
                                root.clearRange()
                            }
                        }
                    }

                    // ---- actual clips ----
                    Repeater {
                        model: modelData.clips
                        delegate: Rectangle {
                            id: clipRect
                            required property var modelData
                            required property int index

                            property int trackIndex: laneItem.trackIndex
                            property real dragOffsetSec: 0      // live offset while dragging
                            property bool snapBypassed: false   // Ctrl held -> free movement
                            // Only once the pointer has actually moved — a plain
                            // click must not flash the clip into origin-marker state.
                            // Option-drag leaves the original in place, so it isn't
                            // an "origin" and shouldn't be dimmed either.
                            property bool dragging: clipMa.didDrag && !clipMa.duplicating
                            readonly property bool selected: root.clipSelected(trackIndex, index)

                            // same seconds->pixels mapping as the playhead, so a clip
                            // and the playhead can never disagree about where a
                            // moment in time is
                            // Trim preview comes from the root, so every clip in
                            // the set moves its edges together while dragging.
                            readonly property bool trimming:
                                root.trimActive && root.inDragSet(trackIndex, index)
                            readonly property real shownStart:
                                modelData.start + (trimming ? root.trimDeltaStart : 0)
                            readonly property real shownEnd:
                                modelData.end + (trimming ? root.trimDeltaEnd : 0)

                            x: shownStart * lanesArea.pxPerSecond - lanesArea.xOffset
                            width: Math.max(2, (shownEnd - shownStart) * lanesArea.pxPerSecond)
                            y: 4
                            height: parent.height - 9
                            radius: 4
                            color: Qt.rgba(trackColour.r, trackColour.g, trackColour.b,
                                           dragging ? 0.42 : (selected ? 0.66 : 0.28))
                            border.color: dragging ? (snapBypassed ? root.textHi : root.accent)
                                        : selected ? root.accent : trackColour
                            border.width: (dragging || selected) ? 2 : 1
                            clip: true
                            z: dragging ? 40 : (selected ? 2 : 1)
                            opacity: dragging ? 0.9 : 1
                            Behavior on color { ColorAnimation { duration: 90 } }

                            // Selected clips get a solid accent title bar. A border
                            // alone reads as "this clip has a colour", not as
                            // "this clip is the one Delete will remove".
                            Rectangle {
                                anchors { left: parent.left; right: parent.right; top: parent.top }
                                height: 17
                                color: root.accent
                                visible: clipRect.selected
                            }

                            Text {
                                anchors { left: parent.left; leftMargin: 6; top: parent.top; topMargin: 4 }
                                text: modelData.name
                                color: clipRect.selected ? root.onAccent : root.textHi
                                font.pixelSize: 10; font.bold: true
                            }
                            Text {
                                anchors { left: parent.left; leftMargin: 6; bottom: parent.bottom; bottomMargin: 4 }
                                text: (clipRect.shownEnd - clipRect.shownStart).toFixed(1) + "s"
                                color: root.textDim; font.pixelSize: 9
                            }

                            // ---- MIDI notes ----
                            // Pitch maps to the clip's own note range with a
                            // little padding, so a two-note clip doesn't draw
                            // both notes on the same line.

            Item {
                                anchors.fill: parent
                                anchors.topMargin: 16
                                anchors.bottomMargin: 14
                                visible: clipRect.modelData.midi === true
                                clip: true

                                readonly property int loPitch: root.pitchWindow(clipRect.modelData).lo
                                readonly property int hiPitch: root.pitchWindow(clipRect.modelData).hi
                                readonly property int span: Math.max(1, hiPitch - loPitch)

                                Repeater {
                                    model: clipRect.modelData.notes || []
                                    Rectangle {
                                        required property var modelData
                                        readonly property real noteH:
                                            Math.max(2, Math.min(7, parent.height / parent.span))

                                        x: (modelData.start - clipRect.shownStart) * lanesArea.pxPerSecond
                                        width: Math.max(2, (modelData.end - modelData.start)
                                                           * lanesArea.pxPerSecond)
                                        // Higher pitch = higher up the clip.
                                        y: parent.height - noteH
                                           - ((modelData.pitch - parent.loPitch) / parent.span)
                                             * (parent.height - noteH)
                                        height: noteH
                                        radius: 1
                                        color: root.textHi
                                        opacity: 0.35 + 0.65 * (modelData.velocity / 127)
                                    }
                                }
                            }

                            // "empty" marker, so a MIDI clip with no notes
                            // doesn't look like a rendering failure
                            Text {
                                anchors.centerIn: parent
                                visible: clipRect.modelData.midi === true
                                         && (clipRect.modelData.notes || []).length === 0
                                text: "double-click to add notes"
                                color: root.textDim; font.pixelSize: 9
                            }

                            // ---- waveform ----
                            // The image provider needs the whole picture in
                            // one request, so a live trim/duplicate drag would
                            // otherwise refetch every frame; width is rounded
                            // to a coarse step so it only regenerates when the
                            // shape would actually look different.
                            Image {
                                anchors.fill: parent
                                anchors.topMargin: 16
                                anchors.bottomMargin: 14
                                // fileToken 0 is a real, valid token — "|| -1"
                                // would coerce it to -1 since 0 is falsy in JS,
                                // hiding every clip using the first-ever file.
                                visible: clipRect.modelData.midi === false
                                         && clipRect.modelData.kind !== "movie"
                                         && clipRect.modelData.fileToken !== undefined
                                         && clipRect.modelData.fileToken >= 0
                                fillMode: Image.Stretch
                                cache: true
                                asynchronous: false
                                smooth: true

                                readonly property int quantWidth: Math.max(20, Math.round(width / 20) * 20)

                                // Dragging the left edge later hides that much
                                // more of the file's own start (preserveSync in
                                // resizeClip) — add the live delta so the
                                // preview matches what a commit would actually
                                // reveal, not just the pre-drag offset.
                                readonly property real liveOffset:
                                    (clipRect.modelData.sourceOffset || 0)
                                    + (clipRect.trimming ? root.trimDeltaStart : 0)

                                // '/' rather than a symbol like '|': QUrl
                                // percent-encodes non-path characters when it
                                // parses this string, and the id the provider
                                // receives is that encoded form, not this
                                // literal one.
                                source: visible
                                        ? "image://waveform/" + clipRect.modelData.fileToken + "/"
                                          + Math.round(liveOffset * 1000) + "/"
                                          + Math.round((clipRect.shownEnd - clipRect.shownStart) * 1000) + "/"
                                          + quantWidth
                                        : ""
                            }

                            // ---- movie clip filmstrip ----
                            // Reference only — no waveform/notes, and (below)
                            // no trim handles or Option-drag-duplicate: this
                            // app never edits the video itself. Same
                            // width-quantization throttle as the waveform
                            // Image, so this doesn't spawn a new ffmpeg call
                            // on every pixel of a live drag/zoom.
                            Image {
                                anchors.fill: parent
                                anchors.topMargin: 16
                                anchors.bottomMargin: 14
                                visible: clipRect.modelData.kind === "movie"
                                         && clipRect.modelData.fileToken !== undefined
                                         && clipRect.modelData.fileToken >= 0
                                fillMode: Image.Stretch
                                cache: true
                                asynchronous: false
                                smooth: true

                                readonly property int quantWidth: Math.max(20, Math.round(width / 20) * 20)

                                source: visible
                                        ? "image://videothumb/" + clipRect.modelData.fileToken + "/"
                                          + Math.round((clipRect.modelData.end - clipRect.modelData.start) * 1000) + "/"
                                          + quantWidth
                                        : ""
                            }

                            // Fallback for a movie clip whose file couldn't be
                            // tokenized (shouldn't normally happen) — reads
                            // clearly as "picture, not audio", not a failure.
                            Text {
                                anchors.centerIn: parent
                                visible: clipRect.modelData.kind === "movie"
                                         && !(clipRect.modelData.fileToken !== undefined
                                              && clipRect.modelData.fileToken >= 0)
                                text: "🎬  " + modelData.name
                                color: root.textDim; font.pixelSize: 10
                            }

                            MouseArea {
                                id: clipMa
                                anchors.fill: parent
                                cursorShape: Qt.OpenHandCursor
                                preventStealing: true

                                property real pressSceneX: 0
                                property real pressSceneY: 0
                                property bool didDrag: false      // click vs drag
                                property bool duplicating: false  // Option held

                                onPressed: (e) => {
                                    // Record where the grab started in LANE space. The
                                    // clip then follows the mouse *delta*, so grabbing
                                    // it anywhere (start, middle, end) moves it by
                                    // exactly how far the mouse moved — it never jumps
                                    // so the clip start snaps to the cursor.
                                    var p = mapToItem(lanesArea, e.x, e.y)
                                    pressSceneX = p.x
                                    pressSceneY = p.y
                                    didDrag = false
                                    root.dropTrack = clipRect.trackIndex
                                    // Movie clips are reference-only (see the
                                    // filmstrip-placeholder comment above): no
                                    // trim, duplicate, or multi-clip set — just
                                    // a simple reposition, so they skip the
                                    // shared drag-set machinery entirely.
                                    if (clipRect.modelData.kind !== "movie")
                                        root.buildDragSet(clipRect.trackIndex, clipRect.index)
                                }

                                onPositionChanged: (e) => {
                                    if (!pressed) return
                                    var p = mapToItem(lanesArea, e.x, e.y)

                                    if (clipRect.modelData.kind === "movie") {
                                        if (!didDrag && Math.abs(p.x - pressSceneX) < 4) return
                                        didDrag = true
                                        var bypassM = (e.modifiers & (Qt.ControlModifier | Qt.MetaModifier)) !== 0
                                        var deltaM = (p.x - pressSceneX) / lanesArea.pxPerSecond
                                        var rawM = clipRect.modelData.start + deltaM
                                        var targetM = bypassM ? Math.max(0, rawM) : lanesArea.snap(rawM)
                                        clipRect.snapBypassed = bypassM
                                        clipRect.dragOffsetSec = Math.max(-clipRect.modelData.start,
                                                                          targetM - clipRect.modelData.start)
                                        return
                                    }

                                    // A few pixels of slop, so a click with a
                                    // shaky hand still selects instead of moving.
                                    if (!didDrag && Math.abs(p.x - pressSceneX) < 4
                                                 && Math.abs(p.y - pressSceneY) < 4)
                                        return
                                    didDrag = true
                                    duplicating = (e.modifiers & Qt.AltModifier) !== 0

                                    // horizontal: pure delta, clamped so it can't go before 0
                                    var deltaSec = (p.x - pressSceneX) / lanesArea.pxPerSecond
                                    var raw = clipRect.modelData.start + deltaSec

                                    // Holding Ctrl (or Cmd — Qt maps them differently
                                    // on macOS, so accept either) bypasses the grid
                                    // for as long as it's held, then snapping resumes.
                                    var bypass = (e.modifiers & (Qt.ControlModifier | Qt.MetaModifier)) !== 0
                                    clipRect.snapBypassed = bypass

                                    // Snap the resulting start, not the delta, so the
                                    // clip lands ON the grid rather than keeping any
                                    // off-grid offset it started with.
                                    var target = bypass ? Math.max(0, raw) : lanesArea.snap(raw)

                                    // feed the floating ghost
                                    root.clipDragActive = true
                                    root.clipDragStartSec = target
                                    root.clipDragLenSec = clipRect.modelData.end - clipRect.modelData.start
                                    root.clipDragName = clipRect.modelData.name
                                    root.clipDragColour = laneItem.trackColour
                                    root.clipDragDuplicating = duplicating
                                    clipRect.dragOffsetSec =
                                        Math.max(-clipRect.modelData.start, target - clipRect.modelData.start)

                                    // vertical: which lane is the cursor over?
                                    root.dropTrack = lanesArea.trackIndexAtY(p.y)

                                    // Shared by every ghost in a multi-clip drag.
                                    root.dragDeltaSec = clipRect.dragOffsetSec
                                    root.dragTrackDelta = (root.dropTrack >= 0)
                                        ? root.dropTrack - clipRect.trackIndex : 0
                                }

                                onDoubleClicked: {
                                    // A real piano roll now handles note entry;
                                    // double-click just opens it.
                                    if (clipRect.modelData.midi === true)
                                        root.openPianoRoll(clipRect.trackIndex, clipRect.index)
                                }

                                onReleased: (e) => {
                                    if (!didDrag) {
                                        // Plain click selects; Shift adds to the selection.
                                        root.selectClip(clipRect.trackIndex, clipRect.index,
                                                        (e.modifiers & Qt.ShiftModifier) !== 0)
                                        root.clipDragActive = false
                                        root.dropTrack = -1
                                        root.dragSet = []
                                        root.dragGhosts = []
                                        root.dragFromRange = false
                                        root.dragIsSet = false
                                        return
                                    }

                                    if (clipRect.modelData.kind === "movie") {
                                        var newStartM = clipRect.modelData.start + clipRect.dragOffsetSec
                                        clipRect.dragOffsetSec = 0
                                        clipRect.snapBypassed = false
                                        didDrag = false
                                        audioEngine.moveMovieClip(clipRect.trackIndex, newStartM)
                                        return
                                    }

                                    var newStart = clipRect.modelData.start + clipRect.dragOffsetSec
                                    // dropTrack is -1 when the pointer is past the last
                                    // track: the engine then makes a new track for it.
                                    var target = root.dropTrack
                                    var dup = duplicating
                                    clipRect.dragOffsetSec = 0
                                    clipRect.snapBypassed = false
                                    root.clipDragActive = false
                                    root.dropTrack = -1
                                    didDrag = false
                                    duplicating = false

                                    root.finishClipDrag(clipRect.trackIndex, clipRect.index,
                                                        newStart, target, dup)
                                }
                            }

                            // ---- trim handles ----
                            // Declared after the body MouseArea so they take the
                            // press at the edges; the body still handles the middle.
                            component TrimHandle: MouseArea {
                                property bool leftEdge: true
                                property real pressSceneX: 0
                                property bool active: false
                                // Group limits, in delta form.
                                property real loDelta: 0
                                property real hiDelta: 0

                                width: Math.max(4, Math.min(9, clipRect.width / 3))
                                cursorShape: Qt.SizeHorCursor
                                hoverEnabled: true
                                preventStealing: true

                                onPressed: (e) => {
                                    pressSceneX = mapToItem(lanesArea, e.x, e.y).x

                                    // Same set as a move: a range's contents, a
                                    // multi-selection, or just this clip.
                                    root.buildDragSet(clipRect.trackIndex, clipRect.index)

                                    // The engine works out how far the shared
                                    // delta can travel before ANY member runs
                                    // out of source or gets too short.
                                    var l = audioEngine.clipSetTrimLimits(root.dragSet)
                                    loDelta = leftEdge ? l.minStartDelta : l.minEndDelta
                                    hiDelta = leftEdge ? l.maxStartDelta : l.maxEndDelta

                                    root.trimDeltaStart = 0
                                    root.trimDeltaEnd = 0
                                    root.trimActive = true
                                    active = true
                                }

                                onPositionChanged: (e) => {
                                    if (!pressed) return
                                    var x = mapToItem(lanesArea, e.x, e.y).x
                                    var delta = (x - pressSceneX) / lanesArea.pxPerSecond
                                    var bypass = (e.modifiers & (Qt.ControlModifier | Qt.MetaModifier)) !== 0

                                    // Snap the grabbed clip's own edge to the
                                    // grid, then apply the resulting delta to
                                    // the whole set — so the clip under the
                                    // pointer lands on the grid and the others
                                    // keep their offsets relative to it.
                                    var edge = (leftEdge ? clipRect.modelData.start
                                                         : clipRect.modelData.end) + delta
                                    if (!bypass) edge = lanesArea.snap(edge)

                                    var d = edge - (leftEdge ? clipRect.modelData.start
                                                             : clipRect.modelData.end)
                                    d = Math.max(loDelta, Math.min(hiDelta, d))

                                    if (leftEdge) root.trimDeltaStart = d
                                    else          root.trimDeltaEnd = d
                                }

                                onReleased: {
                                    active = false
                                    var set = root.dragSet
                                    var ds = root.trimDeltaStart
                                    var de = root.trimDeltaEnd

                                    root.trimActive = false
                                    root.trimDeltaStart = 0
                                    root.trimDeltaEnd = 0
                                    root.dragSet = []
                                    root.dragGhosts = []
                                    root.dragFromRange = false
                                    root.dragIsSet = false

                                    if (Math.abs(ds) > 0.0001 || Math.abs(de) > 0.0001)
                                        audioEngine.resizeClipsBy(set, ds, de)
                                }

                                // The grab affordance: a bar that lights up under
                                // the pointer, so the edges don't look inert.
                                Rectangle {
                                    anchors.fill: parent
                                    color: parent.active ? root.accent
                                         : parent.containsMouse ? Qt.rgba(root.textHi.r, root.textHi.g,
                                                                          root.textHi.b, 0.55)
                                         : "transparent"
                                    Behavior on color { ColorAnimation { duration: 90 } }
                                }
                            }

                            // Movie clips never trim — they're a reference to
                            // the whole source file (see the scope note by
                            // the filmstrip placeholder above). An invisible
                            // MouseArea receives no input at all in QtQuick,
                            // so hiding it is enough to disable it, not just
                            // to hide the affordance.
                            TrimHandle {
                                leftEdge: true
                                visible: clipRect.modelData.kind !== "movie"
                                anchors { left: parent.left; top: parent.top; bottom: parent.bottom }
                            }
                            TrimHandle {
                                leftEdge: false
                                visible: clipRect.modelData.kind !== "movie"
                                anchors { right: parent.right; top: parent.top; bottom: parent.bottom }
                            }

                        }
                    }
                }
            }

            // ---- "+" row, sits under the last track in the track-list region ----
            footer: Item {
                width: lanes.width
                height: 44

                Rectangle {
                    width: lanesArea.headerWidth
                    height: parent.height
                    color: addMa.containsMouse ? root.surfaceHi : "transparent"
                    Behavior on color { ColorAnimation { duration: 120 } }

                    Rectangle {   // row separator, matching the tracks above
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                        height: 1; color: root.stroke
                    }

                    Row {
                        anchors { left: parent.left; leftMargin: 22; verticalCenter: parent.verticalCenter }
                        spacing: 8
                        Text {
                            text: "+"
                            color: addMa.containsMouse ? root.accent : root.textDim
                            font.pixelSize: 16; font.bold: true
                            anchors.verticalCenter: parent.verticalCenter
                        }
                        Text {
                            text: "Add track"
                            color: addMa.containsMouse ? root.textHi : root.textDim
                            font.pixelSize: 12
                            anchors.verticalCenter: parent.verticalCenter
                        }
                    }

                    MouseArea {
                        id: addMa
                        anchors.fill: parent
                        hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onClicked: root.pickerOpen = true
                    }
                }
            }
        }
        }

        // ================= movie viewport =================
        // Right-docked, not a modal — the point is to watch the video while
        // working on OTHER tracks (mixing, FX), so it stays up alongside the
        // timeline and device panel rather than covering them.
        Item {
            id: movieViewport
            anchors { top: topBar.bottom; right: parent.right; bottom: transport.top }

            readonly property bool open: root.movieViewportOpen && root.movieTrackIndex >= 0
            width: open ? 320 : 0
            visible: width > 1
            clip: true
            Behavior on width { NumberAnimation { duration: 200; easing.type: Easing.OutCubic } }

            Rectangle {
                anchors.fill: parent
                color: root.surface
                Rectangle {   // left edge separator, matching devicePanel's top one
                    anchors { left: parent.left; top: parent.top; bottom: parent.bottom }
                    width: 1; color: root.stroke
                }
            }

            Column {
                anchors { fill: parent; margins: 12 }
                spacing: 8

                Row {
                    width: parent.width
                    Text {
                        text: "MOVIE"
                        color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                    }
                    Item { width: parent.width - 60; height: 1 }   // spacer, pushes close right
                    Rectangle {
                        width: 20; height: 20; radius: 4
                        color: viewportCloseMa.containsMouse ? root.surfaceHi : "transparent"
                        Text {
                            anchors.centerIn: parent; text: "×"
                            color: root.textHi; font.pixelSize: 13
                        }
                        MouseArea {
                            id: viewportCloseMa
                            anchors.fill: parent; hoverEnabled: true
                            cursorShape: Qt.PointingHandCursor
                            onClicked: root.movieViewportOpen = false
                        }
                    }
                }

                Rectangle {
                    width: parent.width
                    height: width * 9 / 16   // 16:9 letterbox; real content just fits inside
                    color: "black"
                    radius: 4
                    clip: true

                    VideoOutput {
                        id: viewportOutput
                        anchors.fill: parent
                        fillMode: VideoOutput.PreserveAspectFit
                    }
                }

                Text {
                    width: parent.width
                    text: root.movieTrackIndex >= 0 && root.movieTrackIndex < audioEngine.tracks.length
                          ? audioEngine.tracks[root.movieTrackIndex].name : ""
                    color: root.textDim; font.pixelSize: 9
                    elide: Text.ElideMiddle
                }

                Text {
                    width: parent.width
                    wrapMode: Text.WordWrap
                    text: "Reference only — no audio here (comes from the linked track); "
                          + "sync is best-effort, not frame-accurate."
                    color: root.textDim; font.pixelSize: 8
                }
            }

            // No audioOutput assigned on purpose: Qt6 MediaPlayer only routes
            // audio through an explicitly assigned AudioOutput, so leaving it
            // unset is what keeps this silent. Real audio plays through the
            // linked Tracktion wave clip — assigning one here would double it
            // and, worse, run on a second, independently-clocked audio path.
            MediaPlayer {
                id: viewportPlayer
                source: movieViewport.open ? audioEngine.movieFileUrl(root.movieTrackIndex) : ""
                videoOutput: viewportOutput

                // "Loaded" only means the demuxer/decoder is ready — nothing
                // reaches the VideoOutput's sink until the pipeline actually
                // runs once. Priming with play()-then-pause() (the standard
                // Qt Multimedia trick for a paused "poster frame") is what
                // makes a freshly opened, never-played viewport show anything
                // at all instead of a black rectangle.
                onMediaStatusChanged: {
                    if ((mediaStatus === MediaPlayer.LoadedMedia || mediaStatus === MediaPlayer.BufferedMedia)
                        && playbackState === MediaPlayer.StoppedState) {
                        play()
                        pause()
                    }
                }
            }

            // Best-effort sync, not sample-accurate genlock. Two different
            // rules depending on transport state:
            //  - PLAYING: nudge toward the engine's position only once drift
            //    passes a threshold, rather than reseeking every tick (which
            //    would stutter/pop a live stream).
            //  - STOPPED: always pin exactly to the playhead. There's no
            //    stream to protect from stutter, and this is what makes the
            //    viewport show the right frame while parked/scrubbing —
            //    without it, both positions sit at 0 at rest and the "only
            //    nudge past a threshold" rule never fires even once, so nothing
            //    ever gets decoded/displayed until playback actually starts.
            // Rides the SAME 33ms cadence the engine already drives the
            // playhead with, rather than a second, separate polling timer.
            Connections {
                target: audioEngine
                function onTransportChanged() {
                    if (!movieViewport.open) return

                    if (audioEngine.playing && viewportPlayer.playbackState !== MediaPlayer.PlayingState)
                        viewportPlayer.play()
                    else if (!audioEngine.playing && viewportPlayer.playbackState === MediaPlayer.PlayingState)
                        viewportPlayer.pause()

                    var engineMs = audioEngine.positionSeconds * 1000
                    if (!audioEngine.playing || Math.abs(viewportPlayer.position - engineMs) > 40)
                        viewportPlayer.position = engineMs
                }
            }
        }

        // ================= device chain panel =================
        // Ableton's bottom strip: the selected track's chain, instrument first,
        // then effects, with a "+" in every gap so a device can go anywhere.
        // Internal Tracktion plugins ship no editor component, so parameters
        // are rendered from the engine's automatable-parameter list instead of
        // embedding a plug-in window.
        Item {
            id: devicePanel
            anchors { left: parent.left; right: parent.right; bottom: transport.top }

            readonly property bool shown: root.panelTrack >= 0
            height: shown ? 208 : 0
            visible: height > 1
            clip: true
            Behavior on height { NumberAnimation { duration: 200; easing.type: Easing.OutCubic } }

            Rectangle {
                anchors.fill: parent
                color: root.surface
                Rectangle {
                    anchors { left: parent.left; right: parent.right; top: parent.top }
                    height: 1; color: root.stroke
                }
            }

            Column {
                anchors { fill: parent; margins: 12 }
                spacing: 10

                // ---- title ----
                Row {
                    spacing: 8
                    Text {
                        text: root.panelTrack >= 0 && root.panelTrack < audioEngine.tracks.length
                              ? audioEngine.tracks[root.panelTrack].name.toUpperCase() : ""
                        color: root.textDim
                        font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                    }
                    Text {
                        text: root.panelDevices.length === 0 ? "· no devices" : ""
                        color: root.textDim; font.pixelSize: 9
                    }
                }

                // ---- the chain: [+] device [+] device [+] ----
                Row {
                    id: chainRow
                    spacing: 4
                    height: 34

                    component AddSlot: Rectangle {
                        property int slot: 0
                        width: 20; height: 34; radius: 5
                        color: addMa.containsMouse ? root.accent : "transparent"
                        border.color: addMa.containsMouse ? root.accent : root.stroke
                        border.width: 1
                        Behavior on color { ColorAnimation { duration: 100 } }
                        Text {
                            anchors.centerIn: parent; text: "+"
                            color: addMa.containsMouse ? root.onAccent : root.textDim
                            font.pixelSize: 14; font.bold: true
                        }
                        MouseArea {
                            id: addMa
                            anchors.fill: parent
                            hoverEnabled: true
                            cursorShape: Qt.PointingHandCursor
                            onClicked: { root.panelAddSlot = parent.slot; root.devicePickerOpen = true }
                        }
                    }

                    AddSlot { slot: 0 }

                    Repeater {
                        model: root.panelDevices

                        Row {
                            required property var modelData
                            required property int index
                            spacing: 4

                            Rectangle {
                                readonly property bool showEditorBtn: modelData.external === true && modelData.hasEditor === true
                                width: Math.max(96, nameT.width + 54 + (showEditorBtn ? 15 : 0)); height: 34; radius: 5
                                color: root.panelDeviceIndex === index
                                       ? Qt.rgba(root.accent.r, root.accent.g, root.accent.b, 0.22)
                                       : root.fieldBg
                                border.color: root.panelDeviceIndex === index ? root.accent
                                            : modelData.isSynth ? root.textDim : root.stroke
                                border.width: 1
                                Behavior on color { ColorAnimation { duration: 110 } }

                                MouseArea {
                                    anchors.fill: parent
                                    cursorShape: Qt.PointingHandCursor
                                    onClicked: { root.panelDeviceIndex = index; root.refreshParams() }
                                }

                                Text {
                                    id: nameT
                                    anchors { left: parent.left; leftMargin: 9; verticalCenter: parent.verticalCenter }
                                    text: modelData.name
                                    color: root.textHi
                                    font.pixelSize: 11
                                    font.bold: modelData.isSynth
                                }

                                // reorder + remove
                                Row {
                                    anchors { right: parent.right; rightMargin: 5; verticalCenter: parent.verticalCenter }
                                    spacing: 2

                                    component MiniBtn: Text {
                                        property bool active: true
                                        signal hit
                                        width: 13
                                        horizontalAlignment: Text.AlignHCenter
                                        color: !active ? Qt.rgba(root.textDim.r, root.textDim.g, root.textDim.b, 0.3)
                                             : mm.containsMouse ? root.textHi : root.textDim
                                        font.pixelSize: 11; font.bold: true
                                        MouseArea {
                                            id: mm
                                            anchors.fill: parent; anchors.margins: -2
                                            hoverEnabled: true
                                            enabled: parent.active
                                            cursorShape: Qt.PointingHandCursor
                                            onClicked: parent.hit()
                                        }
                                    }

                                    MiniBtn {
                                        // A scanned plugin's OWN native editor UI, opened in its own
                                        // real OS window (see AudioEngine::openPluginEditor) — not
                                        // rendered here in QML at all. Only shown when the device
                                        // actually has one; internal devices keep using the fader UI
                                        // below as their only control surface.
                                        text: "↗"; visible: parent.parent.showEditorBtn
                                        onHit: audioEngine.openPluginEditor(root.panelTrack, index)
                                    }
                                    MiniBtn {
                                        text: "‹"; active: index > 0
                                        onHit: { audioEngine.moveDevice(root.panelTrack, index, index - 1)
                                                 root.panelDeviceIndex = index - 1 }
                                    }
                                    MiniBtn {
                                        text: "›"; active: index < root.panelDevices.length - 1
                                        onHit: { audioEngine.moveDevice(root.panelTrack, index, index + 1)
                                                 root.panelDeviceIndex = index + 1 }
                                    }
                                    MiniBtn {
                                        text: "×"
                                        onHit: audioEngine.removeDevice(root.panelTrack, index)
                                    }
                                }
                            }

                            AddSlot { slot: index + 1 }
                        }
                    }
                }

                // ---- parameters of the selected device ----
                Rectangle {
                    width: parent.width
                    height: 118
                    radius: 6
                    color: root.background
                    border.color: root.stroke; border.width: 1
                    clip: true

                    Text {
                        anchors.centerIn: parent
                        visible: root.panelParams.length === 0
                        text: root.panelDevices.length === 0
                              ? "No devices on this track — use + to add one"
                              : "This device has no parameters"
                        color: root.textDim; font.pixelSize: 10
                    }

                    Flickable {
                        anchors { fill: parent; margins: 8 }
                        contentWidth: paramFlow.width
                        clip: true
                        boundsBehavior: Flickable.StopAtBounds

                        Row {
                            id: paramFlow
                            spacing: 10
                            height: parent.height

                            Repeater {
                                model: root.panelParams

                                // A vertical fader per parameter. Everything is
                                // normalised 0..1; the text under it is the
                                // plugin's own formatting of the real value.
                                Column {
                                    required property var modelData
                                    required property int index
                                    width: 54
                                    spacing: 3

                                    Text {
                                        width: parent.width
                                        text: modelData.name
                                        elide: Text.ElideRight
                                        color: root.textDim
                                        font.pixelSize: 8
                                        horizontalAlignment: Text.AlignHCenter
                                    }

                                    Rectangle {
                                        width: parent.width; height: 58
                                        radius: 4
                                        color: root.fieldBg
                                        border.color: pMa.pressed ? root.accent : root.stroke
                                        border.width: 1

                                        Rectangle {
                                            anchors { left: parent.left; right: parent.right
                                                      bottom: parent.bottom; margins: 2 }
                                            height: Math.max(2, (parent.height - 4) * modelData.value)
                                            radius: 3
                                            color: root.accent
                                            opacity: 0.85
                                        }

                                        MouseArea {
                                            id: pMa
                                            anchors.fill: parent
                                            preventStealing: true
                                            cursorShape: Qt.SizeVerCursor
                                            function apply (y) {
                                                var v = 1 - Math.max(0, Math.min(1, y / height))
                                                audioEngine.setDeviceParameter(root.panelTrack,
                                                                               root.panelDeviceIndex,
                                                                               index, v)
                                                root.refreshParams()
                                            }
                                            onPressed: (e) => apply(e.y)
                                            onPositionChanged: (e) => { if (pressed) apply(e.y) }
                                        }
                                    }

                                    Text {
                                        width: parent.width
                                        text: modelData.text
                                        elide: Text.ElideRight
                                        color: root.textHi
                                        font.pixelSize: 8; font.family: "Menlo"
                                        horizontalAlignment: Text.AlignHCenter
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ================= start screen (no tracks yet) =================
        Item {
            id: startScreen
            // Same region lanesArea occupies — as a root-level sibling, filling the
            // whole window would paint over the top bar and transport.
            anchors { top: topBar.bottom; left: parent.left; right: parent.right; bottom: transport.top }

            readonly property bool showing: audioEngine.tracks.length === 0
            opacity: showing ? 1 : 0
            visible: opacity > 0.01          // stop catching clicks once faded out
            property real slideY: showing ? 0 : -18
            transform: Translate { y: startScreen.slideY }
            Behavior on opacity { NumberAnimation { duration: 220; easing.type: Easing.OutCubic } }
            Behavior on slideY  { NumberAnimation { duration: 260; easing.type: Easing.OutCubic } }

            Rectangle { anchors.fill: parent; color: root.background }

            Column {
                anchors.centerIn: parent
                width: Math.min(640, parent.width - 80)
                spacing: 18

                Text {
                    text: "Start a project"
                    color: root.textHi; font.pixelSize: 20; font.bold: true
                }
                Text {
                    text: "Pick a track type, or open something you were working on."
                    color: root.textDim; font.pixelSize: 12
                }

                Text {
                    text: "TRACK TYPE"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }
                TrackTypePicker { width: parent.width }

                Text {
                    text: "TEMPLATES"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }
                Row {
                    spacing: 12
                    TypeCard {
                        title: "4-Track Stems"
                        sub: "Drums · Bass · Vocals · Other"
                        onPicked: {
                            var names = ["Drums", "Bass", "Vocals", "Other"]
                            for (var i = 0; i < names.length; ++i) {
                                audioEngine.addAudioTrack()
                                audioEngine.setTrackName(audioEngine.tracks.length - 1, names[i])
                            }
                        }
                    }
                    TypeCard {
                        title: "MIDI Sketch"
                        sub: "Melody + Bass, 4OSC"
                        onPicked: {
                            audioEngine.addMidiTrack()
                            audioEngine.setTrackName(audioEngine.tracks.length - 1, "Melody")
                            audioEngine.addMidiTrack()
                            audioEngine.setTrackName(audioEngine.tracks.length - 1, "Bass")
                        }
                    }
                    TypeCard { title: "Mixing";   sub: "Not built yet"; enabled: false }
                    TypeCard { title: "Mastering"; sub: "Not built yet"; enabled: false }
                }

                // ---- separator, then recent projects ----
                Rectangle { width: parent.width; height: 1; color: root.stroke }

                Text {
                    text: "YOUR PROJECTS"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }
                Text {
                    text: "Nothing saved yet — Cmd+S once you have something worth keeping."
                    color: root.textDim; font.pixelSize: 11; opacity: 0.7
                    visible: root.projectList.length === 0
                }
                Flow {
                    width: parent.width
                    spacing: 8
                    visible: root.projectList.length > 0

                    Repeater {
                        model: root.projectList
                        Rectangle {
                            required property string modelData
                            width: nameT2.width + 24; height: 28; radius: 6
                            color: pMa2.containsMouse ? root.surfaceHi : root.fieldBg
                            border.color: root.stroke; border.width: 1
                            Behavior on color { ColorAnimation { duration: 100 } }
                            Text {
                                id: nameT2
                                anchors.centerIn: parent
                                text: modelData
                                color: root.textHi; font.pixelSize: 11
                            }
                            MouseArea {
                                id: pMa2
                                anchors.fill: parent
                                hoverEnabled: true
                                cursorShape: Qt.PointingHandCursor
                                onClicked: audioEngine.loadProject(modelData)
                            }
                        }
                    }
                }
            }
        }


        // ================= transport =================
        Rectangle {
            id: transport
            anchors.bottom: parent.bottom
            width: parent.width

            // Only present once there's something to transport. Slides away when
            // empty so it isn't occupying the window permanently.
            readonly property bool shown: audioEngine.tracks.length > 0
            height: shown ? 92 : 0
            clip: true
            opacity: shown ? 1 : 0
            Behavior on height  { NumberAnimation { duration: 220; easing.type: Easing.OutCubic } }
            Behavior on opacity { NumberAnimation { duration: 180 } }
            color: root.surface
            Rectangle { anchors.top: parent.top; width: parent.width; height: 1; color: root.stroke }

            Column {
                anchors.centerIn: parent
                spacing: 12
                width: parent.width - 40

                // playhead
                Rectangle {
                    width: parent.width; height: 4; radius: 2; color: root.stroke
                    Rectangle {
                        width: parent.width * Math.min(1, audioEngine.positionFraction)
                        height: parent.height; radius: 2; color: root.accent
                    }
                }

                Row {
                    anchors.horizontalCenter: parent.horizontalCenter
                    spacing: 10

                    component PillButton: Rectangle {
                        property alias label: t.text
                        property bool primary: false
                        property bool ready: true
                        signal clicked
                        width: 150; height: 34; radius: 8
                        opacity: ready ? 1 : 0.45
                        color: !ready ? root.surfaceHi
                             : ma.pressed ? Qt.darker(primary ? root.accent : root.surfaceHi, 1.2)
                             : ma.containsMouse ? (primary ? Qt.lighter(root.accent, 1.1) : root.fieldBgHot)
                             : (primary ? root.accent : root.surfaceHi)
                        border.color: primary && ready ? "transparent" : root.stroke
                        border.width: 1
                        Behavior on color { ColorAnimation { duration: 110 } }
                        Behavior on opacity { NumberAnimation { duration: 150 } }
                        Text {
                            id: t; anchors.centerIn: parent
                            color: parent.ready && parent.primary ? root.onAccent : root.textHi
                            font.pixelSize: 12; font.bold: true
                        }
                        MouseArea {
                            id: ma; anchors.fill: parent
                            enabled: parent.ready
                            hoverEnabled: true
                            cursorShape: Qt.PointingHandCursor
                            onClicked: parent.clicked()
                        }
                    }

                    PillButton {
                        // Waits for the audio device to actually be running.
                        // On a healthy launch that's immediate; it matters after
                        // switching output device, when the graph is rebuilding.
                        ready: audioEngine.engineReady
                        label: !audioEngine.engineReady ? "starting audio…"
                             : audioEngine.playing ? "■  Stop" : "▶  Play"
                        primary: true
                        onClicked: audioEngine.togglePlay()
                    }
                }

                Text {
                    anchors.horizontalCenter: parent.horizontalCenter
                    text: audioEngine.status
                    color: root.textDim; font.pixelSize: 11
                }
            }
        }
    }

    // ================= piano roll =================
    // Opened by double-clicking a MIDI clip. A big overlay rather than a
    // panel squeezed into the bottom strip — note entry needs room to see
    // pitch and time clearly, which the tiny in-clip preview can't give.
    Item {
        anchors.fill: parent
        visible: root.pianoRollOpen
        z: 700

        readonly property var clipData: root.pianoRollClipData()

        Scrim { sourceItem: appContent; onDismissed: root.closePianoRoll() }

        Rectangle {
            id: rollBox
            anchors.centerIn: parent
            width: Math.min(parent.width - 80, 1100)
            height: Math.min(parent.height - 100, 640)
            radius: root.radius
            color: root.surface
            border.color: root.stroke; border.width: 1
            clip: true

            MouseArea { anchors.fill: parent }   // swallow clicks to the scrim

            readonly property var midiClip: parent.clipData
            readonly property real rollBaseSec: midiClip ? midiClip.start : 0
            readonly property real rollLenSec: midiClip ? Math.max(0.1, midiClip.end - midiClip.start) : 1

            // Fixed zoom: no wheel/zoom UI in this pass, but the canvas is
            // still fully scrollable in both directions so nothing is
            // unreachable, just not resizable to fit the window.
            readonly property real pxPerSec: 140
            readonly property real rowH: 14
            readonly property real secPerBeat: 60.0 / Math.max(1, audioEngine.bpm)
            // Smallest step a click snaps to and the default length of a
            // newly placed note.
            readonly property real gridUnit: secPerBeat / 4

            function snap (sec) { return Math.max(0, Math.round(sec / gridUnit) * gridUnit) }

            // ---- header ----
            Rectangle {
                id: rollHeader
                anchors { left: parent.left; right: parent.right; top: parent.top }
                height: 40
                color: root.surfaceHi
                border.color: root.stroke; border.width: 1

                Column {
                    anchors { left: parent.left; leftMargin: 14; verticalCenter: parent.verticalCenter }
                    spacing: 1
                    Text {
                        text: rollBox.midiClip ? rollBox.midiClip.name : ""
                        color: root.textHi; font.pixelSize: 12; font.bold: true
                    }
                    Text {
                        text: root.pianoRollTrack >= 0 && root.pianoRollTrack < audioEngine.tracks.length
                              ? audioEngine.tracks[root.pianoRollTrack].name : ""
                        color: root.textDim; font.pixelSize: 9
                    }
                }

                Text {
                    anchors.centerIn: parent
                    text: "Cmd/Ctrl+click to add · drag to move · drag right edge to resize · Delete to remove"
                    color: root.textDim; font.pixelSize: 9
                }

                Rectangle {
                    anchors { right: parent.right; rightMargin: 10; verticalCenter: parent.verticalCenter }
                    width: 24; height: 24; radius: 5
                    color: rollCloseMa.containsMouse ? root.surfaceHi : "transparent"
                    border.color: root.stroke; border.width: 1
                    Text {
                        anchors.centerIn: parent; text: "×"
                        color: root.textHi; font.pixelSize: 14
                    }
                    MouseArea {
                        id: rollCloseMa
                        anchors.fill: parent; hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onClicked: root.closePianoRoll()
                    }
                }
            }

            // ---- key strip + note canvas, sharing one vertical scroll ----
            Flickable {
                id: rollFlick
                anchors { left: parent.left; right: parent.right
                          top: rollHeader.bottom; bottom: velocityLane.top }
                contentWidth: Math.max(width, 72 + rollBox.rollLenSec * rollBox.pxPerSec + 40)
                contentHeight: 128 * rollBox.rowH
                clip: true
                boundsBehavior: Flickable.StopAtBounds

                // Centre the view on the clip's own note range. Called from
                // root.openPianoRoll() on every actual open, NOT just from
                // Component.onCompleted — rollFlick is a plain nested Item
                // (not a Loader), so it's created once at app startup
                // regardless of pianoRollOpen, and relying on
                // Component.onCompleted alone meant this only ever ran once,
                // at startup, before any clip existed — every subsequent
                // open kept whatever scroll position that first (wrong,
                // fallback-data) computation produced, never the real note
                // range of whatever clip was actually opened.
                function recenterOnNotes () {
                    var w = root.pitchWindow(rollBox.midiClip || { lowPitch: 60, highPitch: 60 })
                    var midPitch = (w.lo + w.hi) / 2
                    var y = (127 - midPitch) * rollBox.rowH - rollFlick.height / 2
                    rollFlick.contentY = Math.max(0, Math.min(rollFlick.contentHeight - rollFlick.height, y))
                }
                Component.onCompleted: recenterOnNotes()

                // ---- piano keys (left, scrolls with pitch) ----
                Column {
                    id: keyCol
                    x: 0
                    width: 72
                    Repeater {
                        model: 128
                        Rectangle {
                            required property int index
                            readonly property int pitch: 127 - index
                            readonly property bool isBlack: [1,3,6,8,10].indexOf(pitch % 12) >= 0
                            width: 72; height: rollBox.rowH
                            color: isBlack ? (root.darkMode ? "#0c0d11" : "#c7ccd6")
                                           : (root.darkMode ? "#1c1f28" : "#f5f6f9")
                            border.color: root.stroke; border.width: 1
                            Text {
                                visible: pitch % 12 === 0    // label C notes only
                                anchors { left: parent.left; leftMargin: 4; verticalCenter: parent.verticalCenter }
                                text: "C" + (Math.floor(pitch / 12) - 1)
                                color: root.textDim; font.pixelSize: 8
                            }
                        }
                    }
                }

                // ---- note canvas ----
                Item {
                    id: canvas
                    x: keyCol.width
                    width: rollBox.rollLenSec * rollBox.pxPerSec
                    height: keyCol.height

                    // pitch rows
                    Column {
                        Repeater {
                            model: 128
                            Rectangle {
                                required property int index
                                readonly property int pitch: 127 - index
                                width: canvas.width; height: rollBox.rowH
                                color: pitch % 12 === 0
                                       ? Qt.rgba(root.textDim.r, root.textDim.g, root.textDim.b, 0.08)
                                       : "transparent"
                                Rectangle {   // row separator
                                    anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                                    height: 1; color: root.stroke; opacity: 0.4
                                }
                            }
                        }
                    }

                    // beat/bar grid, anchored at the clip's own start
                    Repeater {
                        model: Math.ceil(rollBox.rollLenSec / rollBox.secPerBeat) + 1
                        Rectangle {
                            required property int index
                            x: index * rollBox.secPerBeat * rollBox.pxPerSec
                            width: (index % 4 === 0) ? 2 : 1
                            height: canvas.height
                            color: root.stroke
                            opacity: (index % 4 === 0) ? 0.7 : 0.3
                        }
                    }

                    // existing notes
                    Repeater {
                        model: rollBox.midiClip ? rollBox.midiClip.notes : []
                        Rectangle {
                            id: noteRect
                            required property var modelData
                            required property int index
                            readonly property bool selected: root.pianoRollSelectedNote === index

                            // Live-dragged position/size while a drag is in progress;
                            // falls back to the model's real position otherwise. This
                            // is what makes the note visually track the mouse before
                            // the engine call on release actually commits anything —
                            // same "move the rectangle live, commit once on release"
                            // shape as clip dragging elsewhere in this file.
                            property real baseX: (modelData.start - rollBox.rollBaseSec) * rollBox.pxPerSec
                            property real baseY: (127 - modelData.pitch) * rollBox.rowH
                            property real baseW: Math.max (3, (modelData.end - modelData.start) * rollBox.pxPerSec)
                            property bool moving: false
                            property bool resizing: false
                            property real dragX: baseX
                            property real dragY: baseY
                            property real dragW: baseW

                            x: moving || resizing ? dragX : baseX
                            y: moving ? dragY : baseY
                            width: resizing ? dragW : baseW
                            height: rollBox.rowH - 1
                            radius: 2
                            color: selected ? root.accent
                                   : Qt.rgba(root.accent.r, root.accent.g, root.accent.b,
                                            0.35 + 0.55 * (modelData.velocity / 127))
                            border.color: selected ? root.onAccent : "transparent"
                            border.width: selected ? 1 : 0

                            // body: click to select, drag to move (time + pitch)
                            MouseArea {
                                id: bodyMa
                                anchors { fill: parent; rightMargin: 6 }   // leave room for the resize handle
                                cursorShape: Qt.PointingHandCursor
                                property real pressDX: 0
                                property real pressDY: 0

                                onPressed: (e) => {
                                    root.pianoRollSelectedNote = noteRect.index
                                    pressDX = e.x
                                    pressDY = e.y
                                    noteRect.dragX = noteRect.baseX
                                    noteRect.dragY = noteRect.baseY
                                    noteRect.moving = true
                                }
                                onPositionChanged: (e) => {
                                    if (!noteRect.moving) return
                                    noteRect.dragX = noteRect.baseX + (e.x - pressDX)
                                    noteRect.dragY = noteRect.baseY + (e.y - pressDY)
                                }
                                onReleased: {
                                    if (!noteRect.moving) return
                                    noteRect.moving = false
                                    var newStartSec = rollBox.snap(
                                        rollBox.rollBaseSec + noteRect.dragX / rollBox.pxPerSec - rollBox.rollBaseSec)
                                    var newPitch = Math.max(0, Math.min(127, 127 - Math.round(noteRect.dragY / rollBox.rowH)))
                                    audioEngine.moveNote(root.pianoRollTrack, root.pianoRollClip,
                                                         noteRect.index, newPitch, newStartSec)
                                }
                            }

                            // resize handle: right edge, drag to change length
                            Rectangle {
                                width: 6
                                anchors { top: parent.top; bottom: parent.bottom; right: parent.right }
                                color: "transparent"
                                MouseArea {
                                    anchors.fill: parent
                                    anchors.margins: -2
                                    cursorShape: Qt.SizeHorCursor
                                    property real pressX: 0
                                    onPressed: (e) => {
                                        root.pianoRollSelectedNote = noteRect.index
                                        pressX = mapToItem(canvas, e.x, 0).x
                                        noteRect.dragW = noteRect.baseW
                                        noteRect.resizing = true
                                    }
                                    onPositionChanged: (e) => {
                                        if (!noteRect.resizing) return
                                        var nowX = mapToItem(canvas, e.x, 0).x
                                        noteRect.dragW = Math.max(3, noteRect.baseW + (nowX - pressX))
                                    }
                                    onReleased: {
                                        if (!noteRect.resizing) return
                                        noteRect.resizing = false
                                        var newEndSec = rollBox.snap(
                                            rollBox.rollBaseSec + (noteRect.baseX + noteRect.dragW) / rollBox.pxPerSec
                                            - rollBox.rollBaseSec)
                                        audioEngine.resizeNote(root.pianoRollTrack, root.pianoRollClip,
                                                               noteRect.index, newEndSec)
                                    }
                                }
                            }
                        }
                    }

                    // click (with modifier) on empty canvas adds a note;
                    // plain click clears the selection
                    MouseArea {
                        anchors.fill: parent
                        z: -1   // notes above, this only catches empty space
                        onClicked: (e) => {
                            var addModifier = (e.modifiers & (Qt.ControlModifier | Qt.MetaModifier)) !== 0
                            if (!addModifier) { root.pianoRollSelectedNote = -1; return }
                            if (!rollBox.midiClip) return

                            var sec = rollBox.rollBaseSec + rollBox.snap(e.x / rollBox.pxPerSec)
                            var pitch = 127 - Math.floor(e.y / rollBox.rowH)
                            audioEngine.addNote(root.pianoRollTrack, root.pianoRollClip,
                                                pitch, sec, rollBox.gridUnit, 100)
                        }
                    }
                }
            }

            // ---- velocity lane: one bar per note, drag vertically to set 1-127 ----
            Rectangle {
                id: velocityLane
                anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                height: 64
                color: root.surfaceHi
                border.color: root.stroke; border.width: 1
                clip: true

                Text {
                    anchors { left: parent.left; leftMargin: 6; top: parent.top; topMargin: 3 }
                    text: "VELOCITY"
                    color: root.textDim; font.pixelSize: 8; font.letterSpacing: 1
                }

                Item {
                    id: velCanvas
                    // Same x-origin (72 = key strip width) and horizontal scroll as
                    // the note canvas above, so a bar always sits under its note —
                    // only rollFlick.contentX matters here, not contentY (pitch
                    // scroll is irrelevant to a velocity lane).
                    x: 72 - rollFlick.contentX
                    y: 0
                    width: rollBox.rollLenSec * rollBox.pxPerSec
                    height: parent.height

                    Repeater {
                        model: rollBox.midiClip ? rollBox.midiClip.notes : []
                        Rectangle {
                            required property var modelData
                            required property int index
                            readonly property bool selected: root.pianoRollSelectedNote === index
                            readonly property real barX: (modelData.start - rollBox.rollBaseSec) * rollBox.pxPerSec

                            property bool dragging: false
                            property int liveVelocity: modelData.velocity

                            x: barX
                            width: 6
                            readonly property real frac: (dragging ? liveVelocity : modelData.velocity) / 127
                            y: velCanvas.height - 4 - frac * (velCanvas.height - 12)
                            height: frac * (velCanvas.height - 12) + 4
                            radius: 1
                            color: selected ? root.accent
                                   : Qt.rgba(root.accent.r, root.accent.g, root.accent.b, 0.6)

                            MouseArea {
                                anchors { fill: parent; margins: -3 }
                                cursorShape: Qt.SizeVerCursor
                                onPressed: {
                                    root.pianoRollSelectedNote = parent.index
                                    parent.liveVelocity = parent.modelData.velocity
                                    parent.dragging = true
                                }
                                onPositionChanged: (e) => {
                                    if (!parent.dragging) return
                                    var localY = mapToItem(velCanvas, 0, e.y).y
                                    var v = Math.round ((1 - (localY - 4) / (velCanvas.height - 12)) * 127)
                                    parent.liveVelocity = Math.max(1, Math.min(127, v))
                                }
                                onReleased: {
                                    if (!parent.dragging) return
                                    parent.dragging = false
                                    audioEngine.setNoteVelocity(root.pianoRollTrack, root.pianoRollClip,
                                                                parent.index, parent.liveVelocity)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ================= audio settings =================
    Item {
        anchors.fill: parent
        visible: root.settingsOpen
        z: 600

        Scrim { sourceItem: appContent; onDismissed: root.settingsOpen = false }

        Rectangle {
            anchors.centerIn: parent
            width: 520
            height: settingsCol.height + 44
            radius: root.radius
            color: Qt.rgba(root.background.r, root.background.g, root.background.b, 0.82)
            border.color: root.stroke; border.width: 1
            MouseArea { anchors.fill: parent }   // swallow clicks

            Column {
                id: settingsCol
                anchors { left: parent.left; right: parent.right; margins: 22
                          verticalCenter: parent.verticalCenter }
                spacing: 14

                Text {
                    text: "AUDIO"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }

                Column {
                    spacing: 4
                    width: parent.width
                    Text { text: "Output device"; color: root.textHi; font.pixelSize: 12; font.bold: true }
                    Text {
                        text: audioEngine.deviceSummary
                        color: root.textDim; font.pixelSize: 10; font.family: "Menlo"
                    }
                }

                // device list — the current one is highlighted
                Rectangle {
                    width: parent.width
                    height: Math.min(260, Math.max(44, deviceList.contentHeight + 8))
                    radius: 6
                    color: root.fieldBg
                    border.color: root.stroke; border.width: 1
                    clip: true

                    ListView {
                        id: deviceList
                        anchors.fill: parent
                        anchors.margins: 4
                        model: audioEngine.outputDevices
                        clip: true
                        boundsBehavior: Flickable.StopAtBounds

                        delegate: Rectangle {
                            required property string modelData
                            readonly property bool isCurrent: modelData === audioEngine.currentOutputDevice
                            width: deviceList.width
                            height: 30
                            radius: 4
                            color: isCurrent ? root.accent
                                 : (devMa.containsMouse ? root.surfaceHi : "transparent")
                            Behavior on color { ColorAnimation { duration: 100 } }

                            Text {
                                anchors { left: parent.left; leftMargin: 10; verticalCenter: parent.verticalCenter }
                                width: parent.width - 20
                                elide: Text.ElideRight
                                text: modelData
                                color: parent.isCurrent ? root.onAccent : root.textHi
                                font.pixelSize: 11
                            }
                            MouseArea {
                                id: devMa
                                anchors.fill: parent
                                hoverEnabled: true
                                cursorShape: Qt.PointingHandCursor
                                onClicked: audioEngine.setOutputDevice(parent.modelData)
                            }
                        }
                    }
                }

                Text {
                    width: parent.width
                    wrapMode: Text.WordWrap
                    text: "Changing device restarts the audio graph. If output goes quiet after "
                          + "switching, press stop and play again."
                    color: root.textDim; font.pixelSize: 10
                }

                Rectangle { width: parent.width; height: 1; color: root.stroke }

                Text {
                    text: "EDITING"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }

                SettingSwitch {
                    label: "Overlapping clips"
                    detail: audioEngine.allowOverlappingClips
                            ? "Clips can sit on top of each other on one track and play together."
                            : "A clip cuts away whatever it lands on — the one you place wins."
                    checked: audioEngine.allowOverlappingClips
                    onToggled: (v) => audioEngine.allowOverlappingClips = v
                }

                Rectangle { width: parent.width; height: 1; color: root.stroke }

                Text {
                    text: "PROJECT"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }

                Column {
                    width: parent.width
                    spacing: 4
                    Text { text: "Project name"; color: root.textHi; font.pixelSize: 12; font.bold: true }
                    Rectangle {
                        width: 220; height: 26; radius: 5
                        color: root.fieldBg
                        border.color: nameInput.activeFocus ? root.accent : root.stroke
                        border.width: 1
                        TextInput {
                            id: nameInput
                            anchors.fill: parent; anchors.margins: 6
                            text: audioEngine.projectName
                            color: root.textHi; font.pixelSize: 11
                            selectByMouse: true
                            verticalAlignment: Text.AlignVCenter
                            onAccepted: { audioEngine.projectName = text; focus = false }
                            onActiveFocusChanged: if (!activeFocus) audioEngine.projectName = text
                        }
                    }
                    Text {
                        width: 220
                        wrapMode: Text.WordWrap
                        // Stale note from before project save/load existed —
                        // it's the real save filename now (Cmd+S), not a
                        // future promise.
                        text: "Used for the window title and as the save file name (Cmd+S)."
                        color: root.textDim; font.pixelSize: 9
                    }
                }

                Rectangle { width: parent.width; height: 1; color: root.stroke }

                Text {
                    text: "EXPORT"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }

                Grid {
                    width: parent.width
                    columns: 2
                    columnSpacing: 16; rowSpacing: 10

                    Column {
                        spacing: 4
                        Text { text: "Format"; color: root.textDim; font.pixelSize: 9 }
                        Rectangle {
                            width: 100; height: 24; radius: 5
                            color: root.fieldBg; border.color: root.stroke; border.width: 1
                            // WAV only for now — naming this "Format" rather than
                            // hardcoding "WAV" everywhere it's used, so a second
                            // format later is a one-place change, not a find/replace.
                            Text { anchors.centerIn: parent; text: "WAV"; color: root.textHi; font.pixelSize: 10 }
                        }
                    }
                    Column {
                        spacing: 4
                        Text { text: "Bit depth"; color: root.textDim; font.pixelSize: 9 }
                        Rectangle {
                            width: 100; height: 24; radius: 5
                            color: bitDepthMa.containsMouse ? root.surfaceHi : root.fieldBg
                            border.color: root.stroke; border.width: 1
                            Text {
                                anchors.centerIn: parent
                                text: audioEngine.exportBitDepth + "-bit"
                                color: root.textHi; font.pixelSize: 10
                            }
                            MouseArea {
                                id: bitDepthMa
                                anchors.fill: parent; hoverEnabled: true
                                cursorShape: Qt.PointingHandCursor
                                onClicked: {
                                    // Cycle 16 -> 24 -> 32 -> 16 ...
                                    var next = { 16: 24, 24: 32, 32: 16 }
                                    audioEngine.exportBitDepth = next[audioEngine.exportBitDepth] || 16
                                }
                            }
                        }
                    }
                }

                SettingSwitch {
                    label: "Normalize to ceiling"
                    detail: audioEngine.exportNormalizeToCeiling
                            ? "Peak-normalizes the render so its loudest sample sits at the ceiling below."
                            : "Renders at whatever level the mix already sits at."
                    checked: audioEngine.exportNormalizeToCeiling
                    onToggled: (v) => audioEngine.exportNormalizeToCeiling = v
                }

                Row {
                    spacing: 8
                    visible: audioEngine.exportNormalizeToCeiling
                    Text {
                        anchors.verticalCenter: parent.verticalCenter
                        text: "Ceiling (dB)"; color: root.textDim; font.pixelSize: 9
                    }
                    Rectangle {
                        width: 70; height: 24; radius: 5
                        color: root.fieldBg
                        border.color: ceilingInput.activeFocus ? root.accent : root.stroke
                        border.width: 1
                        TextInput {
                            id: ceilingInput
                            anchors.fill: parent; anchors.margins: 6
                            text: audioEngine.exportCeilingDb.toFixed (1)
                            color: root.textHi; font.pixelSize: 10; font.family: "Menlo"
                            selectByMouse: true
                            verticalAlignment: Text.AlignVCenter
                            validator: DoubleValidator { bottom: -24; top: 0; decimals: 1 }
                            onAccepted: { audioEngine.exportCeilingDb = parseFloat (text); focus = false }
                            onActiveFocusChanged: if (!activeFocus) audioEngine.exportCeilingDb = parseFloat (text)
                        }
                    }
                }

                Text {
                    width: parent.width
                    wrapMode: Text.WordWrap
                    text: "True perceptual loudness (LUFS) normalization isn't implemented — "
                          + "Ceiling above does a simple peak-normalize instead."
                    color: root.textDim; font.pixelSize: 9
                }

                Column {
                    width: parent.width
                    spacing: 6

                    Rectangle {
                        width: parent.width; height: 26; radius: 5
                        color: root.fieldBg
                        border.color: exportPathInput.activeFocus ? root.accent : root.stroke
                        border.width: 1
                        TextInput {
                            id: exportPathInput
                            anchors.fill: parent; anchors.margins: 6
                            text: audioEngine.defaultExportPath()
                            color: root.textHi; font.pixelSize: 10; font.family: "Menlo"
                            selectByMouse: true
                            verticalAlignment: Text.AlignVCenter
                        }
                    }

                    Row {
                        spacing: 10
                        Rectangle {
                            width: 110; height: 28; radius: 6
                            color: exportMa.pressed ? Qt.darker (root.accent, 1.2)
                                 : exportMa.containsMouse ? Qt.lighter (root.accent, 1.1) : root.accent
                            Behavior on color { ColorAnimation { duration: 110 } }
                            Text {
                                anchors.centerIn: parent; text: "Export…"
                                color: root.onAccent; font.pixelSize: 11; font.bold: true
                            }
                            MouseArea {
                                id: exportMa
                                anchors.fill: parent; hoverEnabled: true
                                cursorShape: Qt.PointingHandCursor
                                onClicked: audioEngine.renderToFile (exportPathInput.text, -1, -1)
                            }
                        }
                        Text {
                            anchors.verticalCenter: parent.verticalCenter
                            text: audioEngine.status
                            color: root.textDim; font.pixelSize: 9
                            elide: Text.ElideMiddle
                            width: 260
                        }
                    }
                }

                Rectangle {
                    width: 90; height: 30; radius: 6
                    color: closeMa.containsMouse ? root.surfaceHi : root.fieldBg
                    border.color: root.stroke; border.width: 1
                    Text {
                        anchors.centerIn: parent; text: "Close"
                        color: root.textHi; font.pixelSize: 11; font.bold: true
                    }
                    MouseArea {
                        id: closeMa
                        anchors.fill: parent; hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onClicked: root.settingsOpen = false
                    }
                }
            }
        }
    }

    // ================= device picker (from a "+" in the chain) =================
    // Devices come from two sources: Tracktion's built-ins (always present,
    // params drawn from the QML fader UI below) and whatever scanForPlugins()
    // found (VST3/AU on this machine — can be 100+, hence the search field
    // and fixed-height scroll rather than the old ever-growing plain Column).
    property var deviceListCache: []
    property string devicePickerFilter: ""
    readonly property var filteredDeviceList: {
        var q = devicePickerFilter.trim().toLowerCase()
        if (q.length === 0) return deviceListCache
        var out = []
        for (var i = 0; i < deviceListCache.length; ++i) {
            var d = deviceListCache[i]
            if (d.name.toLowerCase().indexOf(q) >= 0
                || (d.manufacturer && d.manufacturer.toLowerCase().indexOf(q) >= 0))
                out.push(d)
        }
        return out
    }
    function refreshDeviceList () { deviceListCache = audioEngine.availableDevices() }

    onDevicePickerOpenChanged: if (devicePickerOpen) { devicePickerFilter = ""; refreshDeviceList() }
    Connections {
        target: audioEngine
        function onPluginScanChanged() { root.refreshDeviceList() }
    }

    Item {
        anchors.fill: parent
        visible: root.devicePickerOpen
        z: 550

        Scrim { sourceItem: appContent; onDismissed: root.devicePickerOpen = false }

        Rectangle {
            anchors.centerIn: parent
            width: 460
            height: 450
            radius: root.radius
            color: Qt.rgba(root.background.r, root.background.g, root.background.b, 0.94)
            border.color: root.stroke; border.width: 1
            MouseArea { anchors.fill: parent }   // swallow clicks

            Column {
                anchors { left: parent.left; right: parent.right; top: parent.top; margins: 20 }
                spacing: 10

                Row {
                    width: parent.width
                    Text {
                        text: "ADD DEVICE"
                        color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                        anchors.verticalCenter: parent.verticalCenter
                    }
                    Item { width: parent.width - 90 - scanBtn.width; height: 1 }
                    Rectangle {
                        id: scanBtn
                        // scanForPlugins() is synchronous and can take minutes on a
                        // plugin-heavy machine (real cost, confirmed against this
                        // machine's own ~110 VST3/AU files) — it blocks the WHOLE UI
                        // thread while it runs, so without this the app would just
                        // look hung with no explanation. scanPending defers the actual
                        // call by one tick so this text change gets a chance to paint
                        // FIRST; there's no real progress feedback during the scan
                        // itself (a threaded/out-of-process scanner would give real
                        // progress, but is infrastructure this doesn't have yet).
                        property bool scanPending: false
                        width: scanBtnText.width + 16; height: 20; radius: 4
                        color: scanMa.containsMouse ? root.accent : "transparent"
                        border.color: root.stroke; border.width: 1
                        Text {
                            id: scanBtnText
                            anchors.centerIn: parent
                            text: scanBtn.scanPending ? "SCANNING… (may take minutes)"
                                  : audioEngine.scannedPluginCount === 0 ? "SCAN FOR PLUGINS"
                                  : "RESCAN (" + audioEngine.scannedPluginCount + ")"
                            color: scanMa.containsMouse ? root.onAccent : root.textDim
                            font.pixelSize: 8; font.bold: true
                        }
                        MouseArea {
                            id: scanMa
                            anchors.fill: parent
                            hoverEnabled: true
                            enabled: !scanBtn.scanPending
                            cursorShape: Qt.PointingHandCursor
                            onClicked: { scanBtn.scanPending = true; scanKickoff.start() }
                        }
                        Timer {
                            id: scanKickoff
                            interval: 30; repeat: false
                            onTriggered: { audioEngine.scanForPlugins(); scanBtn.scanPending = false }
                        }
                    }
                }

                Rectangle {
                    width: parent.width; height: 26; radius: 5
                    color: root.fieldBg
                    border.color: filterInput.activeFocus ? root.accent : root.stroke
                    border.width: 1
                    TextInput {
                        id: filterInput
                        anchors { fill: parent; leftMargin: 8; rightMargin: 8; verticalCenter: parent.verticalCenter }
                        verticalAlignment: TextInput.AlignVCenter
                        color: root.textHi; font.pixelSize: 11
                        objectName: "ptFieldInput"
                        onTextChanged: root.devicePickerFilter = text
                        Text {
                            visible: filterInput.text.length === 0
                            text: "search devices & plugins..."
                            color: root.textDim; font.pixelSize: 11
                            anchors.verticalCenter: parent.verticalCenter
                        }
                    }
                }
            }

            ListView {
                id: deviceListView
                anchors { left: parent.left; right: parent.right; top: parent.top; bottom: parent.bottom
                          margins: 20; topMargin: 82; bottomMargin: 48 }
                clip: true
                spacing: 2
                model: root.filteredDeviceList
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                delegate: Rectangle {
                    required property var modelData
                    width: deviceListView.width; height: 34; radius: 5
                    color: dm.containsMouse ? root.surfaceHi : "transparent"
                    Behavior on color { ColorAnimation { duration: 90 } }

                    Column {
                        anchors { left: parent.left; leftMargin: 10; verticalCenter: parent.verticalCenter }
                        spacing: 1
                        Text {
                            text: modelData.name
                            color: root.textHi; font.pixelSize: 11
                            font.bold: modelData.isSynth
                        }
                        Text {
                            visible: modelData.external === true
                            text: (modelData.format || "") + (modelData.manufacturer ? " · " + modelData.manufacturer : "")
                            color: root.textDim; font.pixelSize: 8
                        }
                    }
                    Text {
                        anchors { right: parent.right; rightMargin: 10; verticalCenter: parent.verticalCenter }
                        text: modelData.isSynth ? "instrument" : "effect"
                        color: modelData.isSynth ? root.accent : root.textDim
                        font.pixelSize: 9
                    }
                    MouseArea {
                        id: dm
                        anchors.fill: parent
                        hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onClicked: {
                            audioEngine.addDevice(root.panelTrack, modelData.type, root.panelAddSlot)
                            root.devicePickerOpen = false
                        }
                    }
                }

                Text {
                    visible: deviceListView.count === 0
                    anchors.centerIn: parent
                    text: root.devicePickerFilter.length > 0 ? "No matches" : "No devices available"
                    color: root.textDim; font.pixelSize: 11
                }
            }

            Text {
                anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 20 }
                wrapMode: Text.WordWrap
                text: "Built-ins use the fader UI below. Scanned plugins with a native editor "
                      + "show a ↗ icon on the device once added."
                color: root.textDim; font.pixelSize: 9
            }
        }
    }

    // ================= open project (Cmd+O) =================
    Item {
        anchors.fill: parent
        visible: root.openPickerOpen
        z: 560

        Scrim { sourceItem: appContent; onDismissed: root.openPickerOpen = false }

        Rectangle {
            anchors.centerIn: parent
            width: 360
            height: openCol.height + 36
            radius: root.radius
            color: Qt.rgba(root.background.r, root.background.g, root.background.b, 0.82)
            border.color: root.stroke; border.width: 1
            MouseArea { anchors.fill: parent }

            Column {
                id: openCol
                anchors { left: parent.left; right: parent.right; margins: 20
                          verticalCenter: parent.verticalCenter }
                spacing: 10

                Text {
                    text: "OPEN PROJECT"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }
                Text {
                    visible: root.projectList.length === 0
                    text: "Nothing saved yet."
                    color: root.textDim; font.pixelSize: 11
                }
                Repeater {
                    model: root.projectList
                    Rectangle {
                        required property string modelData
                        width: parent.width; height: 30; radius: 5
                        color: openMa.containsMouse ? root.surfaceHi : "transparent"
                        Behavior on color { ColorAnimation { duration: 90 } }
                        Text {
                            anchors { left: parent.left; leftMargin: 10; verticalCenter: parent.verticalCenter }
                            text: modelData
                            color: root.textHi; font.pixelSize: 11
                        }
                        MouseArea {
                            id: openMa
                            anchors.fill: parent
                            hoverEnabled: true
                            cursorShape: Qt.PointingHandCursor
                            onClicked: {
                                audioEngine.loadProject(modelData)
                                root.openPickerOpen = false
                            }
                        }
                    }
                }
            }
        }
    }

    // ================= track type picker (from the + button) =================
    Item {
        anchors.fill: parent
        visible: root.pickerOpen
        z: 500

        Scrim { sourceItem: appContent; onDismissed: root.pickerOpen = false }

        Rectangle {
            anchors.centerIn: parent
            width: pickerCol.width + 40
            height: pickerCol.height + 36
            radius: root.radius
            color: Qt.rgba(root.background.r, root.background.g, root.background.b, 0.82)
            border.color: root.stroke; border.width: 1

            // swallow clicks so they don't reach the dismiss scrim
            MouseArea { anchors.fill: parent }

            Column {
                id: pickerCol
                anchors.centerIn: parent
                spacing: 14
                Text {
                    text: "ADD TRACK"
                    color: root.textDim; font.pixelSize: 9; font.letterSpacing: 1; font.bold: true
                }
                TrackTypePicker {}
            }
        }
    }
}
