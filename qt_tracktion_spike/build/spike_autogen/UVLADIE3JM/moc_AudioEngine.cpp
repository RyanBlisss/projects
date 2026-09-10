/****************************************************************************
** Meta object code from reading C++ file 'AudioEngine.h'
**
** Created by: The Qt Meta Object Compiler version 69 (Qt 6.9.3)
**
** WARNING! All changes made in this file will be lost!
*****************************************************************************/

#include "../../../src/AudioEngine.h"
#include <QtCore/qmetatype.h>

#include <QtCore/qtmochelpers.h>

#include <memory>


#include <QtCore/qxptype_traits.h>
#if !defined(Q_MOC_OUTPUT_REVISION)
#error "The header file 'AudioEngine.h' doesn't include <QObject>."
#elif Q_MOC_OUTPUT_REVISION != 69
#error "This file was generated using the moc from 6.9.3. It"
#error "cannot be used with the include files from this version of Qt."
#error "(The moc has changed too much.)"
#endif

#ifndef Q_CONSTINIT
#define Q_CONSTINIT
#endif

QT_WARNING_PUSH
QT_WARNING_DISABLE_DEPRECATED
QT_WARNING_DISABLE_GCC("-Wuseless-cast")
namespace {
struct qt_meta_tag_ZN11AudioEngineE_t {};
} // unnamed namespace

template <> constexpr inline auto AudioEngine::qt_create_metaobjectdata<qt_meta_tag_ZN11AudioEngineE_t>()
{
    namespace QMC = QtMocConstants;
    QtMocHelpers::StringRefStorage qt_stringData {
        "AudioEngine",
        "devicesChanged",
        "",
        "juceTicksChanged",
        "transportChanged",
        "tempoChanged",
        "clickChanged",
        "frameRateChanged",
        "musicalRegionsChanged",
        "pluginScanChanged",
        "engineReadyChanged",
        "overlapPolicyChanged",
        "exportSettingsChanged",
        "projectNameChanged",
        "projectDirtyChanged",
        "deviceChanged",
        "statusChanged",
        "tracksChanged",
        "setMusicalRegion",
        "startSeconds",
        "endSeconds",
        "musical",
        "isMusical",
        "seconds",
        "setOutputDevice",
        "name",
        "setInputDevice",
        "refreshDevices",
        "undo",
        "redo",
        "addAudioTrack",
        "addMidiTrack",
        "addMidiClip",
        "trackIndex",
        "lengthSeconds",
        "addNote",
        "clipIndex",
        "pitch",
        "velocity",
        "removeNote",
        "noteIndex",
        "moveNote",
        "newPitch",
        "newStartSeconds",
        "resizeNote",
        "newEndSeconds",
        "setNoteVelocity",
        "importVideoFile",
        "url",
        "moveMovieClip",
        "movieFileUrl",
        "linkClips",
        "trackA",
        "clipA",
        "trackB",
        "clipB",
        "unlinkClips",
        "linkedPartnerOf",
        "QVariantList",
        "trackDevices",
        "deviceParameters",
        "deviceIndex",
        "setDeviceParameter",
        "paramIndex",
        "normalised",
        "availableDevices",
        "addDevice",
        "type",
        "slot",
        "removeDevice",
        "moveDevice",
        "fromIndex",
        "toIndex",
        "scanForPlugins",
        "openPluginEditor",
        "closePluginEditor",
        "pluginDebugInfo",
        "setTrackName",
        "groupTracks",
        "trackIndices",
        "ungroupTracks",
        "renameGroupAt",
        "groupMembersOf",
        "loadTestAudio",
        "importFile",
        "importFileAt",
        "moveClip",
        "fromTrack",
        "toTrack",
        "moveClipsBy",
        "trackClipPairs",
        "deltaSeconds",
        "trackDelta",
        "clipsInRange",
        "trackFrom",
        "trackTo",
        "duplicateClip",
        "deleteClips",
        "moveTrack",
        "moveTracksBy",
        "delta",
        "deleteTracks",
        "resizeClip",
        "clipTrimLimits",
        "QVariantMap",
        "clipSetTrimLimits",
        "resizeClipsBy",
        "startDelta",
        "endDelta",
        "copyClips",
        "copyRange",
        "paste",
        "clipboardSpanSeconds",
        "hasClipboard",
        "duplicateClipsAfter",
        "duplicateRange",
        "deleteRange",
        "renderToFile",
        "path",
        "togglePlay",
        "setTrackVolume",
        "db",
        "setTrackPan",
        "pan",
        "seekSeconds",
        "s",
        "getFileDurationSeconds",
        "setSilentForTesting",
        "setSafeAudibleLevel",
        "masterDb",
        "applyStartupAudibility",
        "audible",
        "dbIfAudible",
        "saveProject",
        "saveProjectAs",
        "loadProject",
        "recentProjects",
        "loadMostRecentProjectIfAny",
        "defaultExportPath",
        "juceTicks",
        "playing",
        "positionFraction",
        "status",
        "trackNames",
        "tracks",
        "positionSeconds",
        "editLengthSeconds",
        "outputLevelDb",
        "bpm",
        "barsBeats",
        "timecode",
        "clickEnabled",
        "frameRate",
        "musicalRegions",
        "engineReady",
        "allowOverlappingClips",
        "exportBitDepth",
        "exportNormalizeToCeiling",
        "exportCeilingDb",
        "projectName",
        "outputDevices",
        "currentOutputDevice",
        "deviceSummary",
        "inputDevices",
        "currentInputDevice",
        "scannedPluginCount",
        "projectDirty"
    };

    QtMocHelpers::UintData qt_methods {
        // Signal 'devicesChanged'
        QtMocHelpers::SignalData<void()>(1, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'juceTicksChanged'
        QtMocHelpers::SignalData<void()>(3, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'transportChanged'
        QtMocHelpers::SignalData<void()>(4, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'tempoChanged'
        QtMocHelpers::SignalData<void()>(5, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'clickChanged'
        QtMocHelpers::SignalData<void()>(6, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'frameRateChanged'
        QtMocHelpers::SignalData<void()>(7, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'musicalRegionsChanged'
        QtMocHelpers::SignalData<void()>(8, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'pluginScanChanged'
        QtMocHelpers::SignalData<void()>(9, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'engineReadyChanged'
        QtMocHelpers::SignalData<void()>(10, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'overlapPolicyChanged'
        QtMocHelpers::SignalData<void()>(11, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'exportSettingsChanged'
        QtMocHelpers::SignalData<void()>(12, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'projectNameChanged'
        QtMocHelpers::SignalData<void()>(13, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'projectDirtyChanged'
        QtMocHelpers::SignalData<void()>(14, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'deviceChanged'
        QtMocHelpers::SignalData<void()>(15, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'statusChanged'
        QtMocHelpers::SignalData<void()>(16, 2, QMC::AccessPublic, QMetaType::Void),
        // Signal 'tracksChanged'
        QtMocHelpers::SignalData<void()>(17, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'setMusicalRegion'
        QtMocHelpers::MethodData<void(double, double, bool)>(18, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Double, 19 }, { QMetaType::Double, 20 }, { QMetaType::Bool, 21 },
        }}),
        // Method 'isMusical'
        QtMocHelpers::MethodData<bool(double) const>(22, 2, QMC::AccessPublic, QMetaType::Bool, {{
            { QMetaType::Double, 23 },
        }}),
        // Method 'setOutputDevice'
        QtMocHelpers::MethodData<void(const QString &)>(24, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::QString, 25 },
        }}),
        // Method 'setInputDevice'
        QtMocHelpers::MethodData<void(const QString &)>(26, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::QString, 25 },
        }}),
        // Method 'refreshDevices'
        QtMocHelpers::MethodData<void()>(27, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'undo'
        QtMocHelpers::MethodData<void()>(28, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'redo'
        QtMocHelpers::MethodData<void()>(29, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'addAudioTrack'
        QtMocHelpers::MethodData<void()>(30, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'addMidiTrack'
        QtMocHelpers::MethodData<void()>(31, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'addMidiClip'
        QtMocHelpers::MethodData<void(int, double, double)>(32, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Double, 19 }, { QMetaType::Double, 34 },
        }}),
        // Method 'addNote'
        QtMocHelpers::MethodData<void(int, int, int, double, double, int)>(35, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 }, { QMetaType::Int, 37 }, { QMetaType::Double, 19 },
            { QMetaType::Double, 34 }, { QMetaType::Int, 38 },
        }}),
        // Method 'addNote'
        QtMocHelpers::MethodData<void(int, int, int, double, double)>(35, 2, QMC::AccessPublic | QMC::MethodCloned, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 }, { QMetaType::Int, 37 }, { QMetaType::Double, 19 },
            { QMetaType::Double, 34 },
        }}),
        // Method 'removeNote'
        QtMocHelpers::MethodData<void(int, int, int)>(39, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 }, { QMetaType::Int, 40 },
        }}),
        // Method 'moveNote'
        QtMocHelpers::MethodData<void(int, int, int, int, double)>(41, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 }, { QMetaType::Int, 40 }, { QMetaType::Int, 42 },
            { QMetaType::Double, 43 },
        }}),
        // Method 'resizeNote'
        QtMocHelpers::MethodData<void(int, int, int, double)>(44, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 }, { QMetaType::Int, 40 }, { QMetaType::Double, 45 },
        }}),
        // Method 'setNoteVelocity'
        QtMocHelpers::MethodData<void(int, int, int, int)>(46, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 }, { QMetaType::Int, 40 }, { QMetaType::Int, 38 },
        }}),
        // Method 'importVideoFile'
        QtMocHelpers::MethodData<void(const QUrl &, int, double)>(47, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::QUrl, 48 }, { QMetaType::Int, 33 }, { QMetaType::Double, 19 },
        }}),
        // Method 'importVideoFile'
        QtMocHelpers::MethodData<void(const QUrl &, int)>(47, 2, QMC::AccessPublic | QMC::MethodCloned, QMetaType::Void, {{
            { QMetaType::QUrl, 48 }, { QMetaType::Int, 33 },
        }}),
        // Method 'importVideoFile'
        QtMocHelpers::MethodData<void(const QUrl &)>(47, 2, QMC::AccessPublic | QMC::MethodCloned, QMetaType::Void, {{
            { QMetaType::QUrl, 48 },
        }}),
        // Method 'moveMovieClip'
        QtMocHelpers::MethodData<void(int, double)>(49, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Double, 43 },
        }}),
        // Method 'movieFileUrl'
        QtMocHelpers::MethodData<QUrl(int) const>(50, 2, QMC::AccessPublic, QMetaType::QUrl, {{
            { QMetaType::Int, 33 },
        }}),
        // Method 'linkClips'
        QtMocHelpers::MethodData<void(int, int, int, int)>(51, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 52 }, { QMetaType::Int, 53 }, { QMetaType::Int, 54 }, { QMetaType::Int, 55 },
        }}),
        // Method 'unlinkClips'
        QtMocHelpers::MethodData<void(int, int)>(56, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 },
        }}),
        // Method 'linkedPartnerOf'
        QtMocHelpers::MethodData<QVariantList(int, int) const>(57, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 },
        }}),
        // Method 'trackDevices'
        QtMocHelpers::MethodData<QVariantList(int) const>(59, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { QMetaType::Int, 33 },
        }}),
        // Method 'deviceParameters'
        QtMocHelpers::MethodData<QVariantList(int, int) const>(60, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 61 },
        }}),
        // Method 'setDeviceParameter'
        QtMocHelpers::MethodData<void(int, int, int, double)>(62, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 61 }, { QMetaType::Int, 63 }, { QMetaType::Double, 64 },
        }}),
        // Method 'availableDevices'
        QtMocHelpers::MethodData<QVariantList() const>(65, 2, QMC::AccessPublic, 0x80000000 | 58),
        // Method 'addDevice'
        QtMocHelpers::MethodData<void(int, const QString &, int)>(66, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::QString, 67 }, { QMetaType::Int, 68 },
        }}),
        // Method 'removeDevice'
        QtMocHelpers::MethodData<void(int, int)>(69, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 61 },
        }}),
        // Method 'moveDevice'
        QtMocHelpers::MethodData<void(int, int, int)>(70, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 71 }, { QMetaType::Int, 72 },
        }}),
        // Method 'scanForPlugins'
        QtMocHelpers::MethodData<void()>(73, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'openPluginEditor'
        QtMocHelpers::MethodData<bool(int, int)>(74, 2, QMC::AccessPublic, QMetaType::Bool, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 61 },
        }}),
        // Method 'closePluginEditor'
        QtMocHelpers::MethodData<void(int, int)>(75, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 61 },
        }}),
        // Method 'pluginDebugInfo'
        QtMocHelpers::MethodData<QString(int, int) const>(76, 2, QMC::AccessPublic, QMetaType::QString, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 61 },
        }}),
        // Method 'setTrackName'
        QtMocHelpers::MethodData<void(int, const QString &)>(77, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::QString, 25 },
        }}),
        // Method 'groupTracks'
        QtMocHelpers::MethodData<QVariantList(const QVariantList &, const QString &)>(78, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { 0x80000000 | 58, 79 }, { QMetaType::QString, 25 },
        }}),
        // Method 'ungroupTracks'
        QtMocHelpers::MethodData<void(const QVariantList &)>(80, 2, QMC::AccessPublic, QMetaType::Void, {{
            { 0x80000000 | 58, 79 },
        }}),
        // Method 'renameGroupAt'
        QtMocHelpers::MethodData<void(int, const QString &)>(81, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::QString, 25 },
        }}),
        // Method 'groupMembersOf'
        QtMocHelpers::MethodData<QVariantList(int) const>(82, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { QMetaType::Int, 33 },
        }}),
        // Method 'loadTestAudio'
        QtMocHelpers::MethodData<void()>(83, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'importFile'
        QtMocHelpers::MethodData<void(const QUrl &)>(84, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::QUrl, 48 },
        }}),
        // Method 'importFileAt'
        QtMocHelpers::MethodData<void(const QUrl &, int, double)>(85, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::QUrl, 48 }, { QMetaType::Int, 33 }, { QMetaType::Double, 19 },
        }}),
        // Method 'moveClip'
        QtMocHelpers::MethodData<void(int, int, int, double)>(86, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 87 }, { QMetaType::Int, 36 }, { QMetaType::Int, 88 }, { QMetaType::Double, 43 },
        }}),
        // Method 'moveClipsBy'
        QtMocHelpers::MethodData<QVariantList(const QVariantList &, double, int)>(89, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { 0x80000000 | 58, 90 }, { QMetaType::Double, 91 }, { QMetaType::Int, 92 },
        }}),
        // Method 'clipsInRange'
        QtMocHelpers::MethodData<QVariantList(int, int, double, double) const>(93, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { QMetaType::Int, 94 }, { QMetaType::Int, 95 }, { QMetaType::Double, 19 }, { QMetaType::Double, 20 },
        }}),
        // Method 'duplicateClip'
        QtMocHelpers::MethodData<void(int, int, int, double)>(96, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 87 }, { QMetaType::Int, 36 }, { QMetaType::Int, 88 }, { QMetaType::Double, 43 },
        }}),
        // Method 'deleteClips'
        QtMocHelpers::MethodData<void(const QVariantList &)>(97, 2, QMC::AccessPublic, QMetaType::Void, {{
            { 0x80000000 | 58, 90 },
        }}),
        // Method 'moveTrack'
        QtMocHelpers::MethodData<void(int, int)>(98, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 71 }, { QMetaType::Int, 72 },
        }}),
        // Method 'moveTracksBy'
        QtMocHelpers::MethodData<QVariantList(const QVariantList &, int)>(99, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { 0x80000000 | 58, 79 }, { QMetaType::Int, 100 },
        }}),
        // Method 'deleteTracks'
        QtMocHelpers::MethodData<void(const QVariantList &)>(101, 2, QMC::AccessPublic, QMetaType::Void, {{
            { 0x80000000 | 58, 79 },
        }}),
        // Method 'resizeClip'
        QtMocHelpers::MethodData<void(int, int, double, double)>(102, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 }, { QMetaType::Double, 43 }, { QMetaType::Double, 45 },
        }}),
        // Method 'clipTrimLimits'
        QtMocHelpers::MethodData<QVariantMap(int, int) const>(103, 2, QMC::AccessPublic, 0x80000000 | 104, {{
            { QMetaType::Int, 33 }, { QMetaType::Int, 36 },
        }}),
        // Method 'clipSetTrimLimits'
        QtMocHelpers::MethodData<QVariantMap(const QVariantList &) const>(105, 2, QMC::AccessPublic, 0x80000000 | 104, {{
            { 0x80000000 | 58, 90 },
        }}),
        // Method 'resizeClipsBy'
        QtMocHelpers::MethodData<void(const QVariantList &, double, double)>(106, 2, QMC::AccessPublic, QMetaType::Void, {{
            { 0x80000000 | 58, 90 }, { QMetaType::Double, 107 }, { QMetaType::Double, 108 },
        }}),
        // Method 'copyClips'
        QtMocHelpers::MethodData<void(const QVariantList &)>(109, 2, QMC::AccessPublic, QMetaType::Void, {{
            { 0x80000000 | 58, 90 },
        }}),
        // Method 'copyRange'
        QtMocHelpers::MethodData<void(int, int, double, double)>(110, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 94 }, { QMetaType::Int, 95 }, { QMetaType::Double, 19 }, { QMetaType::Double, 20 },
        }}),
        // Method 'paste'
        QtMocHelpers::MethodData<QVariantList(int, double)>(111, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { QMetaType::Int, 33 }, { QMetaType::Double, 19 },
        }}),
        // Method 'clipboardSpanSeconds'
        QtMocHelpers::MethodData<double() const>(112, 2, QMC::AccessPublic, QMetaType::Double),
        // Method 'hasClipboard'
        QtMocHelpers::MethodData<bool() const>(113, 2, QMC::AccessPublic, QMetaType::Bool),
        // Method 'duplicateClipsAfter'
        QtMocHelpers::MethodData<QVariantList(const QVariantList &)>(114, 2, QMC::AccessPublic, 0x80000000 | 58, {{
            { 0x80000000 | 58, 90 },
        }}),
        // Method 'duplicateRange'
        QtMocHelpers::MethodData<void(int, int, double, double)>(115, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 94 }, { QMetaType::Int, 95 }, { QMetaType::Double, 19 }, { QMetaType::Double, 20 },
        }}),
        // Method 'deleteRange'
        QtMocHelpers::MethodData<void(int, int, double, double)>(116, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 94 }, { QMetaType::Int, 95 }, { QMetaType::Double, 19 }, { QMetaType::Double, 20 },
        }}),
        // Method 'renderToFile'
        QtMocHelpers::MethodData<bool(const QString &, double, double)>(117, 2, QMC::AccessPublic, QMetaType::Bool, {{
            { QMetaType::QString, 118 }, { QMetaType::Double, 19 }, { QMetaType::Double, 20 },
        }}),
        // Method 'renderToFile'
        QtMocHelpers::MethodData<bool(const QString &, double)>(117, 2, QMC::AccessPublic | QMC::MethodCloned, QMetaType::Bool, {{
            { QMetaType::QString, 118 }, { QMetaType::Double, 19 },
        }}),
        // Method 'renderToFile'
        QtMocHelpers::MethodData<bool(const QString &)>(117, 2, QMC::AccessPublic | QMC::MethodCloned, QMetaType::Bool, {{
            { QMetaType::QString, 118 },
        }}),
        // Method 'togglePlay'
        QtMocHelpers::MethodData<void()>(119, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'setTrackVolume'
        QtMocHelpers::MethodData<void(int, double)>(120, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Double, 121 },
        }}),
        // Method 'setTrackPan'
        QtMocHelpers::MethodData<void(int, double)>(122, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Int, 33 }, { QMetaType::Double, 123 },
        }}),
        // Method 'seekSeconds'
        QtMocHelpers::MethodData<void(double)>(124, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Double, 125 },
        }}),
        // Method 'getFileDurationSeconds'
        QtMocHelpers::MethodData<double(const QUrl &)>(126, 2, QMC::AccessPublic, QMetaType::Double, {{
            { QMetaType::QUrl, 48 },
        }}),
        // Method 'setSilentForTesting'
        QtMocHelpers::MethodData<void()>(127, 2, QMC::AccessPublic, QMetaType::Void),
        // Method 'setSafeAudibleLevel'
        QtMocHelpers::MethodData<void(float)>(128, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Float, 129 },
        }}),
        // Method 'setSafeAudibleLevel'
        QtMocHelpers::MethodData<void()>(128, 2, QMC::AccessPublic | QMC::MethodCloned, QMetaType::Void),
        // Method 'applyStartupAudibility'
        QtMocHelpers::MethodData<void(bool, float)>(130, 2, QMC::AccessPublic, QMetaType::Void, {{
            { QMetaType::Bool, 131 }, { QMetaType::Float, 132 },
        }}),
        // Method 'saveProject'
        QtMocHelpers::MethodData<bool()>(133, 2, QMC::AccessPublic, QMetaType::Bool),
        // Method 'saveProjectAs'
        QtMocHelpers::MethodData<bool(const QString &)>(134, 2, QMC::AccessPublic, QMetaType::Bool, {{
            { QMetaType::QString, 25 },
        }}),
        // Method 'loadProject'
        QtMocHelpers::MethodData<bool(const QString &)>(135, 2, QMC::AccessPublic, QMetaType::Bool, {{
            { QMetaType::QString, 25 },
        }}),
        // Method 'recentProjects'
        QtMocHelpers::MethodData<QStringList() const>(136, 2, QMC::AccessPublic, QMetaType::QStringList),
        // Method 'loadMostRecentProjectIfAny'
        QtMocHelpers::MethodData<bool()>(137, 2, QMC::AccessPublic, QMetaType::Bool),
        // Method 'defaultExportPath'
        QtMocHelpers::MethodData<QString() const>(138, 2, QMC::AccessPublic, QMetaType::QString),
    };
    QtMocHelpers::UintData qt_properties {
        // property 'juceTicks'
        QtMocHelpers::PropertyData<int>(139, QMetaType::Int, QMC::DefaultPropertyFlags, 1),
        // property 'playing'
        QtMocHelpers::PropertyData<bool>(140, QMetaType::Bool, QMC::DefaultPropertyFlags, 2),
        // property 'positionFraction'
        QtMocHelpers::PropertyData<double>(141, QMetaType::Double, QMC::DefaultPropertyFlags, 2),
        // property 'status'
        QtMocHelpers::PropertyData<QString>(142, QMetaType::QString, QMC::DefaultPropertyFlags, 14),
        // property 'trackNames'
        QtMocHelpers::PropertyData<QStringList>(143, QMetaType::QStringList, QMC::DefaultPropertyFlags, 15),
        // property 'tracks'
        QtMocHelpers::PropertyData<QVariantList>(144, 0x80000000 | 58, QMC::DefaultPropertyFlags | QMC::EnumOrFlag, 15),
        // property 'positionSeconds'
        QtMocHelpers::PropertyData<double>(145, QMetaType::Double, QMC::DefaultPropertyFlags, 2),
        // property 'editLengthSeconds'
        QtMocHelpers::PropertyData<double>(146, QMetaType::Double, QMC::DefaultPropertyFlags, 15),
        // property 'outputLevelDb'
        QtMocHelpers::PropertyData<double>(147, QMetaType::Double, QMC::DefaultPropertyFlags, 2),
        // property 'bpm'
        QtMocHelpers::PropertyData<double>(148, QMetaType::Double, QMC::DefaultPropertyFlags | QMC::Writable | QMC::StdCppSet, 3),
        // property 'barsBeats'
        QtMocHelpers::PropertyData<QString>(149, QMetaType::QString, QMC::DefaultPropertyFlags, 2),
        // property 'timecode'
        QtMocHelpers::PropertyData<QString>(150, QMetaType::QString, QMC::DefaultPropertyFlags, 2),
        // property 'clickEnabled'
        QtMocHelpers::PropertyData<bool>(151, QMetaType::Bool, QMC::DefaultPropertyFlags | QMC::Writable | QMC::StdCppSet, 4),
        // property 'frameRate'
        QtMocHelpers::PropertyData<double>(152, QMetaType::Double, QMC::DefaultPropertyFlags | QMC::Writable | QMC::StdCppSet, 5),
        // property 'musicalRegions'
        QtMocHelpers::PropertyData<QVariantList>(153, 0x80000000 | 58, QMC::DefaultPropertyFlags | QMC::EnumOrFlag, 6),
        // property 'engineReady'
        QtMocHelpers::PropertyData<bool>(154, QMetaType::Bool, QMC::DefaultPropertyFlags, 8),
        // property 'allowOverlappingClips'
        QtMocHelpers::PropertyData<bool>(155, QMetaType::Bool, QMC::DefaultPropertyFlags | QMC::Writable | QMC::StdCppSet, 9),
        // property 'exportBitDepth'
        QtMocHelpers::PropertyData<int>(156, QMetaType::Int, QMC::DefaultPropertyFlags | QMC::Writable | QMC::StdCppSet, 10),
        // property 'exportNormalizeToCeiling'
        QtMocHelpers::PropertyData<bool>(157, QMetaType::Bool, QMC::DefaultPropertyFlags | QMC::Writable | QMC::StdCppSet, 10),
        // property 'exportCeilingDb'
        QtMocHelpers::PropertyData<double>(158, QMetaType::Double, QMC::DefaultPropertyFlags | QMC::Writable | QMC::StdCppSet, 10),
        // property 'projectName'
        QtMocHelpers::PropertyData<QString>(159, QMetaType::QString, QMC::DefaultPropertyFlags | QMC::Writable | QMC::StdCppSet, 11),
        // property 'outputDevices'
        QtMocHelpers::PropertyData<QStringList>(160, QMetaType::QStringList, QMC::DefaultPropertyFlags, 13),
        // property 'currentOutputDevice'
        QtMocHelpers::PropertyData<QString>(161, QMetaType::QString, QMC::DefaultPropertyFlags, 13),
        // property 'deviceSummary'
        QtMocHelpers::PropertyData<QString>(162, QMetaType::QString, QMC::DefaultPropertyFlags, 13),
        // property 'inputDevices'
        QtMocHelpers::PropertyData<QStringList>(163, QMetaType::QStringList, QMC::DefaultPropertyFlags, 13),
        // property 'currentInputDevice'
        QtMocHelpers::PropertyData<QString>(164, QMetaType::QString, QMC::DefaultPropertyFlags, 13),
        // property 'scannedPluginCount'
        QtMocHelpers::PropertyData<int>(165, QMetaType::Int, QMC::DefaultPropertyFlags, 7),
        // property 'projectDirty'
        QtMocHelpers::PropertyData<bool>(166, QMetaType::Bool, QMC::DefaultPropertyFlags, 12),
    };
    QtMocHelpers::UintData qt_enums {
    };
    return QtMocHelpers::metaObjectData<AudioEngine, qt_meta_tag_ZN11AudioEngineE_t>(QMC::MetaObjectFlag{}, qt_stringData,
            qt_methods, qt_properties, qt_enums);
}
Q_CONSTINIT const QMetaObject AudioEngine::staticMetaObject = { {
    QMetaObject::SuperData::link<QObject::staticMetaObject>(),
    qt_staticMetaObjectStaticContent<qt_meta_tag_ZN11AudioEngineE_t>.stringdata,
    qt_staticMetaObjectStaticContent<qt_meta_tag_ZN11AudioEngineE_t>.data,
    qt_static_metacall,
    nullptr,
    qt_staticMetaObjectRelocatingContent<qt_meta_tag_ZN11AudioEngineE_t>.metaTypes,
    nullptr
} };

void AudioEngine::qt_static_metacall(QObject *_o, QMetaObject::Call _c, int _id, void **_a)
{
    auto *_t = static_cast<AudioEngine *>(_o);
    if (_c == QMetaObject::InvokeMetaMethod) {
        switch (_id) {
        case 0: _t->devicesChanged(); break;
        case 1: _t->juceTicksChanged(); break;
        case 2: _t->transportChanged(); break;
        case 3: _t->tempoChanged(); break;
        case 4: _t->clickChanged(); break;
        case 5: _t->frameRateChanged(); break;
        case 6: _t->musicalRegionsChanged(); break;
        case 7: _t->pluginScanChanged(); break;
        case 8: _t->engineReadyChanged(); break;
        case 9: _t->overlapPolicyChanged(); break;
        case 10: _t->exportSettingsChanged(); break;
        case 11: _t->projectNameChanged(); break;
        case 12: _t->projectDirtyChanged(); break;
        case 13: _t->deviceChanged(); break;
        case 14: _t->statusChanged(); break;
        case 15: _t->tracksChanged(); break;
        case 16: _t->setMusicalRegion((*reinterpret_cast< std::add_pointer_t<double>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<bool>>(_a[3]))); break;
        case 17: { bool _r = _t->isMusical((*reinterpret_cast< std::add_pointer_t<double>>(_a[1])));
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 18: _t->setOutputDevice((*reinterpret_cast< std::add_pointer_t<QString>>(_a[1]))); break;
        case 19: _t->setInputDevice((*reinterpret_cast< std::add_pointer_t<QString>>(_a[1]))); break;
        case 20: _t->refreshDevices(); break;
        case 21: _t->undo(); break;
        case 22: _t->redo(); break;
        case 23: _t->addAudioTrack(); break;
        case 24: _t->addMidiTrack(); break;
        case 25: _t->addMidiClip((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3]))); break;
        case 26: _t->addNote((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[5])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[6]))); break;
        case 27: _t->addNote((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[5]))); break;
        case 28: _t->removeNote((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3]))); break;
        case 29: _t->moveNote((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[4])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[5]))); break;
        case 30: _t->resizeNote((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4]))); break;
        case 31: _t->setNoteVelocity((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[4]))); break;
        case 32: _t->importVideoFile((*reinterpret_cast< std::add_pointer_t<QUrl>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3]))); break;
        case 33: _t->importVideoFile((*reinterpret_cast< std::add_pointer_t<QUrl>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2]))); break;
        case 34: _t->importVideoFile((*reinterpret_cast< std::add_pointer_t<QUrl>>(_a[1]))); break;
        case 35: _t->moveMovieClip((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2]))); break;
        case 36: { QUrl _r = _t->movieFileUrl((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])));
            if (_a[0]) *reinterpret_cast< QUrl*>(_a[0]) = std::move(_r); }  break;
        case 37: _t->linkClips((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[4]))); break;
        case 38: _t->unlinkClips((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2]))); break;
        case 39: { QVariantList _r = _t->linkedPartnerOf((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 40: { QVariantList _r = _t->trackDevices((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 41: { QVariantList _r = _t->deviceParameters((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 42: _t->setDeviceParameter((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4]))); break;
        case 43: { QVariantList _r = _t->availableDevices();
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 44: _t->addDevice((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<QString>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3]))); break;
        case 45: _t->removeDevice((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2]))); break;
        case 46: _t->moveDevice((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3]))); break;
        case 47: _t->scanForPlugins(); break;
        case 48: { bool _r = _t->openPluginEditor((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])));
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 49: _t->closePluginEditor((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2]))); break;
        case 50: { QString _r = _t->pluginDebugInfo((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])));
            if (_a[0]) *reinterpret_cast< QString*>(_a[0]) = std::move(_r); }  break;
        case 51: _t->setTrackName((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<QString>>(_a[2]))); break;
        case 52: { QVariantList _r = _t->groupTracks((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<QString>>(_a[2])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 53: _t->ungroupTracks((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1]))); break;
        case 54: _t->renameGroupAt((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<QString>>(_a[2]))); break;
        case 55: { QVariantList _r = _t->groupMembersOf((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 56: _t->loadTestAudio(); break;
        case 57: _t->importFile((*reinterpret_cast< std::add_pointer_t<QUrl>>(_a[1]))); break;
        case 58: _t->importFileAt((*reinterpret_cast< std::add_pointer_t<QUrl>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3]))); break;
        case 59: _t->moveClip((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4]))); break;
        case 60: { QVariantList _r = _t->moveClipsBy((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 61: { QVariantList _r = _t->clipsInRange((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 62: _t->duplicateClip((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4]))); break;
        case 63: _t->deleteClips((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1]))); break;
        case 64: _t->moveTrack((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2]))); break;
        case 65: { QVariantList _r = _t->moveTracksBy((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 66: _t->deleteTracks((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1]))); break;
        case 67: _t->resizeClip((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4]))); break;
        case 68: { QVariantMap _r = _t->clipTrimLimits((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])));
            if (_a[0]) *reinterpret_cast< QVariantMap*>(_a[0]) = std::move(_r); }  break;
        case 69: { QVariantMap _r = _t->clipSetTrimLimits((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1])));
            if (_a[0]) *reinterpret_cast< QVariantMap*>(_a[0]) = std::move(_r); }  break;
        case 70: _t->resizeClipsBy((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3]))); break;
        case 71: _t->copyClips((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1]))); break;
        case 72: _t->copyRange((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4]))); break;
        case 73: { QVariantList _r = _t->paste((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 74: { double _r = _t->clipboardSpanSeconds();
            if (_a[0]) *reinterpret_cast< double*>(_a[0]) = std::move(_r); }  break;
        case 75: { bool _r = _t->hasClipboard();
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 76: { QVariantList _r = _t->duplicateClipsAfter((*reinterpret_cast< std::add_pointer_t<QVariantList>>(_a[1])));
            if (_a[0]) *reinterpret_cast< QVariantList*>(_a[0]) = std::move(_r); }  break;
        case 77: _t->duplicateRange((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4]))); break;
        case 78: _t->deleteRange((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<int>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[4]))); break;
        case 79: { bool _r = _t->renderToFile((*reinterpret_cast< std::add_pointer_t<QString>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[3])));
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 80: { bool _r = _t->renderToFile((*reinterpret_cast< std::add_pointer_t<QString>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2])));
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 81: { bool _r = _t->renderToFile((*reinterpret_cast< std::add_pointer_t<QString>>(_a[1])));
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 82: _t->togglePlay(); break;
        case 83: _t->setTrackVolume((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2]))); break;
        case 84: _t->setTrackPan((*reinterpret_cast< std::add_pointer_t<int>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<double>>(_a[2]))); break;
        case 85: _t->seekSeconds((*reinterpret_cast< std::add_pointer_t<double>>(_a[1]))); break;
        case 86: { double _r = _t->getFileDurationSeconds((*reinterpret_cast< std::add_pointer_t<QUrl>>(_a[1])));
            if (_a[0]) *reinterpret_cast< double*>(_a[0]) = std::move(_r); }  break;
        case 87: _t->setSilentForTesting(); break;
        case 88: _t->setSafeAudibleLevel((*reinterpret_cast< std::add_pointer_t<float>>(_a[1]))); break;
        case 89: _t->setSafeAudibleLevel(); break;
        case 90: _t->applyStartupAudibility((*reinterpret_cast< std::add_pointer_t<bool>>(_a[1])),(*reinterpret_cast< std::add_pointer_t<float>>(_a[2]))); break;
        case 91: { bool _r = _t->saveProject();
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 92: { bool _r = _t->saveProjectAs((*reinterpret_cast< std::add_pointer_t<QString>>(_a[1])));
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 93: { bool _r = _t->loadProject((*reinterpret_cast< std::add_pointer_t<QString>>(_a[1])));
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 94: { QStringList _r = _t->recentProjects();
            if (_a[0]) *reinterpret_cast< QStringList*>(_a[0]) = std::move(_r); }  break;
        case 95: { bool _r = _t->loadMostRecentProjectIfAny();
            if (_a[0]) *reinterpret_cast< bool*>(_a[0]) = std::move(_r); }  break;
        case 96: { QString _r = _t->defaultExportPath();
            if (_a[0]) *reinterpret_cast< QString*>(_a[0]) = std::move(_r); }  break;
        default: ;
        }
    }
    if (_c == QMetaObject::IndexOfMethod) {
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::devicesChanged, 0))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::juceTicksChanged, 1))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::transportChanged, 2))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::tempoChanged, 3))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::clickChanged, 4))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::frameRateChanged, 5))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::musicalRegionsChanged, 6))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::pluginScanChanged, 7))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::engineReadyChanged, 8))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::overlapPolicyChanged, 9))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::exportSettingsChanged, 10))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::projectNameChanged, 11))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::projectDirtyChanged, 12))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::deviceChanged, 13))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::statusChanged, 14))
            return;
        if (QtMocHelpers::indexOfMethod<void (AudioEngine::*)()>(_a, &AudioEngine::tracksChanged, 15))
            return;
    }
    if (_c == QMetaObject::ReadProperty) {
        void *_v = _a[0];
        switch (_id) {
        case 0: *reinterpret_cast<int*>(_v) = _t->juceTicks(); break;
        case 1: *reinterpret_cast<bool*>(_v) = _t->playing(); break;
        case 2: *reinterpret_cast<double*>(_v) = _t->positionFraction(); break;
        case 3: *reinterpret_cast<QString*>(_v) = _t->status(); break;
        case 4: *reinterpret_cast<QStringList*>(_v) = _t->trackNames(); break;
        case 5: *reinterpret_cast<QVariantList*>(_v) = _t->tracks(); break;
        case 6: *reinterpret_cast<double*>(_v) = _t->rawPositionSeconds(); break;
        case 7: *reinterpret_cast<double*>(_v) = _t->editLengthSeconds(); break;
        case 8: *reinterpret_cast<double*>(_v) = _t->outputLevelDb(); break;
        case 9: *reinterpret_cast<double*>(_v) = _t->bpm(); break;
        case 10: *reinterpret_cast<QString*>(_v) = _t->barsBeats(); break;
        case 11: *reinterpret_cast<QString*>(_v) = _t->timecode(); break;
        case 12: *reinterpret_cast<bool*>(_v) = _t->clickEnabled(); break;
        case 13: *reinterpret_cast<double*>(_v) = _t->frameRate(); break;
        case 14: *reinterpret_cast<QVariantList*>(_v) = _t->musicalRegions(); break;
        case 15: *reinterpret_cast<bool*>(_v) = _t->engineReady(); break;
        case 16: *reinterpret_cast<bool*>(_v) = _t->allowOverlappingClips(); break;
        case 17: *reinterpret_cast<int*>(_v) = _t->exportBitDepth(); break;
        case 18: *reinterpret_cast<bool*>(_v) = _t->exportNormalizeToCeiling(); break;
        case 19: *reinterpret_cast<double*>(_v) = _t->exportCeilingDb(); break;
        case 20: *reinterpret_cast<QString*>(_v) = _t->projectName(); break;
        case 21: *reinterpret_cast<QStringList*>(_v) = _t->outputDevices(); break;
        case 22: *reinterpret_cast<QString*>(_v) = _t->currentOutputDevice(); break;
        case 23: *reinterpret_cast<QString*>(_v) = _t->deviceSummary(); break;
        case 24: *reinterpret_cast<QStringList*>(_v) = _t->inputDevices(); break;
        case 25: *reinterpret_cast<QString*>(_v) = _t->currentInputDevice(); break;
        case 26: *reinterpret_cast<int*>(_v) = _t->scannedPluginCount(); break;
        case 27: *reinterpret_cast<bool*>(_v) = _t->projectDirty(); break;
        default: break;
        }
    }
    if (_c == QMetaObject::WriteProperty) {
        void *_v = _a[0];
        switch (_id) {
        case 9: _t->setBpm(*reinterpret_cast<double*>(_v)); break;
        case 12: _t->setClickEnabled(*reinterpret_cast<bool*>(_v)); break;
        case 13: _t->setFrameRate(*reinterpret_cast<double*>(_v)); break;
        case 16: _t->setAllowOverlappingClips(*reinterpret_cast<bool*>(_v)); break;
        case 17: _t->setExportBitDepth(*reinterpret_cast<int*>(_v)); break;
        case 18: _t->setExportNormalizeToCeiling(*reinterpret_cast<bool*>(_v)); break;
        case 19: _t->setExportCeilingDb(*reinterpret_cast<double*>(_v)); break;
        case 20: _t->setProjectName(*reinterpret_cast<QString*>(_v)); break;
        default: break;
        }
    }
}

const QMetaObject *AudioEngine::metaObject() const
{
    return QObject::d_ptr->metaObject ? QObject::d_ptr->dynamicMetaObject() : &staticMetaObject;
}

void *AudioEngine::qt_metacast(const char *_clname)
{
    if (!_clname) return nullptr;
    if (!strcmp(_clname, qt_staticMetaObjectStaticContent<qt_meta_tag_ZN11AudioEngineE_t>.strings))
        return static_cast<void*>(this);
    return QObject::qt_metacast(_clname);
}

int AudioEngine::qt_metacall(QMetaObject::Call _c, int _id, void **_a)
{
    _id = QObject::qt_metacall(_c, _id, _a);
    if (_id < 0)
        return _id;
    if (_c == QMetaObject::InvokeMetaMethod) {
        if (_id < 97)
            qt_static_metacall(this, _c, _id, _a);
        _id -= 97;
    }
    if (_c == QMetaObject::RegisterMethodArgumentMetaType) {
        if (_id < 97)
            *reinterpret_cast<QMetaType *>(_a[0]) = QMetaType();
        _id -= 97;
    }
    if (_c == QMetaObject::ReadProperty || _c == QMetaObject::WriteProperty
            || _c == QMetaObject::ResetProperty || _c == QMetaObject::BindableProperty
            || _c == QMetaObject::RegisterPropertyMetaType) {
        qt_static_metacall(this, _c, _id, _a);
        _id -= 28;
    }
    return _id;
}

// SIGNAL 0
void AudioEngine::devicesChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 0, nullptr);
}

// SIGNAL 1
void AudioEngine::juceTicksChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 1, nullptr);
}

// SIGNAL 2
void AudioEngine::transportChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 2, nullptr);
}

// SIGNAL 3
void AudioEngine::tempoChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 3, nullptr);
}

// SIGNAL 4
void AudioEngine::clickChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 4, nullptr);
}

// SIGNAL 5
void AudioEngine::frameRateChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 5, nullptr);
}

// SIGNAL 6
void AudioEngine::musicalRegionsChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 6, nullptr);
}

// SIGNAL 7
void AudioEngine::pluginScanChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 7, nullptr);
}

// SIGNAL 8
void AudioEngine::engineReadyChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 8, nullptr);
}

// SIGNAL 9
void AudioEngine::overlapPolicyChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 9, nullptr);
}

// SIGNAL 10
void AudioEngine::exportSettingsChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 10, nullptr);
}

// SIGNAL 11
void AudioEngine::projectNameChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 11, nullptr);
}

// SIGNAL 12
void AudioEngine::projectDirtyChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 12, nullptr);
}

// SIGNAL 13
void AudioEngine::deviceChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 13, nullptr);
}

// SIGNAL 14
void AudioEngine::statusChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 14, nullptr);
}

// SIGNAL 15
void AudioEngine::tracksChanged()
{
    QMetaObject::activate(this, &staticMetaObject, 15, nullptr);
}
QT_WARNING_POP
