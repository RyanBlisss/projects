#include <QEventLoop>
#include <QFile>
#include <QFileInfo>
#include <QGuiApplication>
#include <QProcess>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickStyle>
#include <QTimer>
#include <QUrl>

#include "AudioEngine.h"
#include "VideoThumbnailImageProvider.h"
#include "WaveformImageProvider.h"

// ============================================================================
// The whole point of this spike: Qt and JUCE each want to own the event loop.
// Qt owns it here; JUCE runs headless and gets its message queue serviced from
// a Qt timer. If AudioEngine's juce::Timer ticks in the UI, this works.
// ============================================================================
int main (int argc, char* argv[])
{
    // Must come first and on the main thread — creates JUCE's MessageManager
    // and binds it to this thread, without JUCE ever opening a window.
    juce::ScopedJuceInitialiser_GUI juceInitialiser;

    QGuiApplication app (argc, argv);
    QQuickStyle::setStyle ("Basic"); // we style everything ourselves

    AudioEngine audioEngine;

    // --out=NAME lets a specific output device be selected at startup, for
    // isolating device-specific problems without clicking through the UI.
    for (const auto& a : QCoreApplication::arguments())
        if (a.startsWith("--out="))
            audioEngine.setOutputDevice(a.mid(6));

    // ---- CONTROL EXPERIMENT (--nogui) ----
    // Identical Tracktion code, but JUCE owns the message loop and Qt's event
    // loop never runs. If playback stutters here too, Qt is exonerated and the
    // problem is in Tracktion/our usage. If it's smooth here, the Qt event-loop
    // integration is the culprit.
    // ---- MUTE VERIFICATION (--mutecheck) ----
    // Loads the file, applies muting, prints the resulting gain state, exits.
    // Never calls play(), so it physically cannot produce audio.
    // Does moveClip duplicate? Print clip counts per track before/after.
    if (QCoreApplication::arguments().contains ("--movetest"))
    {
        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s: %lld tracks", when, (long long) ts.size());
            for (int i = 0; i < ts.size(); ++i)
            {
                auto m = ts[i].toMap();
                qInfo ("   track %d '%s' clips=%lld", i,
                       m["name"].toString().toUtf8().constData(),
                       (long long) m["clips"].toList().size());
            }
        };

        audioEngine.loadTestAudio();     // track 0 + clip
        audioEngine.addAudioTrack();     // track 1, empty
        dump ("BEFORE");

        audioEngine.moveClip (0, 0, 1, 5.0);
        dump ("AFTER move 0->1");

        audioEngine.duplicateClip (1, 0, 0, 12.0);
        dump ("AFTER duplicate 1->0");

        QVariantList del; del << 1 << 0;      // leave a clip ONLY on track 0
        audioEngine.deleteClips (del);
        dump ("AFTER delete (clip only on track 0)");

        // If the reorder works, the clip should now be reported on track 1.
        audioEngine.moveTrack (0, 1);
        dump ("AFTER moveTrack 0->1");
        return 0;
    }

    // Does the no-overlap policy actually cut, split and delete? Print the clip
    // ranges on one track before and after, with the policy on and off.
    if (QCoreApplication::arguments().contains ("--overlaptest"))
    {
        const QUrl wav = QUrl::fromLocalFile ("/Users/tomastaraba/projekty/mastering_using_python/input.wav");

        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s: %lld tracks", when, (long long) ts.size());
            for (int i = 0; i < ts.size(); ++i)
            {
                auto clips = ts[i].toMap()["clips"].toList();
                juce::String line;
                for (const auto& c : clips)
                {
                    auto m = c.toMap();
                    line << juce::String::formatted (" [%.1f..%.1f]",
                                                     m["start"].toDouble(), m["end"].toDouble());
                }
                qInfo ("   track %d: %lld clips%s", i, (long long) clips.size(),
                       line.isEmpty() ? " (none)" : line.toRawUTF8());
            }
        };

        // --- overlaps ALLOWED (default): two clips should sit on top of each other
        audioEngine.importFileAt (wav, -1, 0.0);     // track 0, 0..150
        audioEngine.importFileAt (wav, 0, 60.0);     // track 0, 60..210
        dump ("OVERLAPS ON  (expect 2 clips, overlapping 60..150)");

        // --- turn the policy OFF: the later clip should cut the earlier one
        audioEngine.setAllowOverlappingClips (false);
        dump ("AFTER switch OFF (expect [0..60] [60..210])");

        // --- drop a clip straight on top of an existing one: fully covered
        audioEngine.importFileAt (wav, 0, 0.0);      // 0..150 covers [0..60] entirely
        dump ("AFTER drop covering the first (expect the 0..60 clip gone)");

        // --- a SHORT clip landing in the MIDDLE of a long one must split it
        const QUrl shortWav = QUrl::fromLocalFile ("/private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short5s.wav");
        audioEngine.setAllowOverlappingClips (true);
        audioEngine.addAudioTrack();
        const int t = audioEngine.tracks().size() - 1;
        audioEngine.importFileAt (wav, t, 0.0);          // 0..150
        audioEngine.setAllowOverlappingClips (false);
        audioEngine.importFileAt (shortWav, t, 40.0);    // 40..45, strictly inside
        dump ("AFTER short clip dropped mid-clip (expect [0..40] [40..45] [45..150])");

        // --- deleting tracks
        QVariantList del; del << 0;
        audioEngine.deleteTracks (del);
        dump ("AFTER deleteTracks [0]");
        return 0;
    }

    // Trim, copy/paste, and the range operations, checked by clip geometry.
    if (QCoreApplication::arguments().contains ("--edittest"))
    {
        const QUrl wav = QUrl::fromLocalFile ("/private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short5s.wav");   // 5s

        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s", when);
            for (int i = 0; i < ts.size(); ++i)
            {
                auto clips = ts[i].toMap()["clips"].toList();
                juce::String line;
                for (const auto& c : clips)
                {
                    auto m = c.toMap();
                    line << juce::String::formatted (" [%.2f..%.2f]",
                                                     m["start"].toDouble(), m["end"].toDouble());
                }
                qInfo ("   track %d:%s", i, line.isEmpty() ? " (empty)" : line.toRawUTF8());
            }
        };

        // ---- 1. trimming ----
        audioEngine.importFileAt (wav, -1, 10.0);      // track 0: 10..15
        dump ("PLACED 5s clip at 10 (expect [10.00..15.00])");

        auto lim = audioEngine.clipTrimLimits (0, 0);
        qInfo ("   limits: minStart=%.2f maxEnd=%.2f  (expect 10.00 / 15.00)",
               lim["minStart"].toDouble(), lim["maxEnd"].toDouble());

        audioEngine.resizeClip (0, 0, 12.0, 15.0);     // drag left edge right
        dump ("TRIM left edge to 12 (expect [12.00..15.00])");

        lim = audioEngine.clipTrimLimits (0, 0);
        qInfo ("   limits now: minStart=%.2f maxEnd=%.2f  (expect 10.00 / 15.00)",
               lim["minStart"].toDouble(), lim["maxEnd"].toDouble());

        audioEngine.resizeClip (0, 0, 12.0, 14.0);     // drag right edge left
        dump ("TRIM right edge to 14 (expect [12.00..14.00])");

        audioEngine.resizeClip (0, 0, 12.0, 99.0);     // past the end of the file
        dump ("TRIM right past source end (expect clamped to [12.00..15.00])");

        audioEngine.resizeClip (0, 0, 0.0, 15.0);      // past the start of the file
        dump ("TRIM left past source start (expect clamped to [10.00..15.00])");

        // ---- 2. copy / paste ----
        audioEngine.resizeClip (0, 0, 11.0, 14.0);     // a 3s slice to copy
        QVariantList sel; sel << 0 << 0;
        audioEngine.copyClips (sel);
        audioEngine.paste (0, 30.0);
        dump ("PASTE at 30 (expect [11.00..14.00] [30.00..33.00])");

        audioEngine.addAudioTrack();
        audioEngine.paste (1, 0.0);
        dump ("PASTE onto track 1 at 0 (expect track 1 [0.00..3.00])");

        // ---- 3. Cmd+D on a clip: the new clip's index comes back so the UI
        //         can move the selection onto it, Ableton-style ----
        auto made = audioEngine.duplicateClipsAfter (sel);   // clip 0 of track 0 = 11..14
        dump ("CMD+D on clip (expect a copy at [14.00..17.00])");
        {
            juce::String pairs;
            for (const auto& v : made) pairs << " " << v.toInt();
            qInfo ("   returned pairs:%s  (expect track 0, the new clip's index)",
                   pairs.toRawUTF8());
        }

        // Spamming Cmd+D on the returned selection should chain forward.
        auto again = audioEngine.duplicateClipsAfter (made);
        dump ("CMD+D again on the returned selection (expect [17.00..20.00])");
        {
            juce::String pairs;
            for (const auto& v : again) pairs << " " << v.toInt();
            qInfo ("   returned pairs:%s", pairs.toRawUTF8());
        }

        // ---- 4. range ops ----
        audioEngine.addAudioTrack();
        audioEngine.importFileAt (wav, 2, 0.0);        // track 2: 0..5
        audioEngine.copyRange (2, 2, 1.0, 3.0);        // a 2s slice out of the middle
        audioEngine.paste (2, 20.0);
        dump ("COPY range 1..3 of track 2, paste at 20 (expect [20.00..22.00])");

        audioEngine.duplicateRange (2, 2, 0.0, 5.0);
        dump ("CMD+D on range 0..5 of track 2 (expect a copy at [5.00..10.00])");

        audioEngine.deleteRange (2, 2, 2.0, 3.0);
        dump ("DELETE range 2..3 of track 2 (expect the clip split around the hole)");
        return 0;
    }

    // Multi-track reorder. Each track gets a clip at a distinct time, so the
    // clip start identifies which track ended up where.
    if (QCoreApplication::arguments().contains ("--tracksmovetest"))
    {
        const QUrl wav = QUrl::fromLocalFile ("/private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short5s.wav");

        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            juce::String line;
            for (int i = 0; i < ts.size(); ++i)
            {
                auto clips = ts[i].toMap()["clips"].toList();
                line << " " << (clips.isEmpty() ? juce::String ("--")
                                : juce::String (clips[0].toMap()["start"].toDouble(), 0));
            }
            qInfo ("%-46s ->%s", when, line.toRawUTF8());
        };

        // 5 tracks, marked by clip start: 0, 10, 20, 30, 40
        for (int i = 0; i < 5; ++i)
            audioEngine.importFileAt (wav, -1, i * 10.0);
        dump ("START (marker = clip start per track)");

        QVariantList sel;
        sel << 0 << 2;                                   // tracks marked 0 and 20
        auto r = audioEngine.moveTracksBy (sel, 2);
        {
            juce::String idx; for (const auto& v : r) idx << " " << v.toInt();
            // 0 lands at slot 2, 20 lands at slot 4; the untouched tracks
            // (10, 30, 40) fill the gaps in their existing order.
            dump ("MOVE {0,20} DOWN 2 (expect 10 30 0 40 20)");
            qInfo ("   new indices:%s   (expect 2 4)", idx.toRawUTF8());
        }

        auto r2 = audioEngine.moveTracksBy (r, -2);      // straight back
        {
            juce::String idx; for (const auto& v : r2) idx << " " << v.toInt();
            dump ("MOVE BACK UP 2 (expect 0 10 20 30 40)");
            qInfo ("   new indices:%s   (expect 0 2)", idx.toRawUTF8());
        }

        QVariantList sel2; sel2 << 3 << 4;
        audioEngine.moveTracksBy (sel2, 5);              // way past the end
        dump ("MOVE {30,40} DOWN 5, clamped (expect no change)");

        QVariantList sel3; sel3 << 1 << 2 << 3;
        audioEngine.moveTracksBy (sel3, -1);
        dump ("MOVE {10,20,30} UP 1 (expect 10 20 30 0 40)");
        return 0;
    }

    // The reported case: a 24s range spanning three tracks, one clip on each.
    // Cmd+D should duplicate all three, not one.
    if (QCoreApplication::arguments().contains ("--rangemultitest"))
    {
        const QUrl wav = QUrl::fromLocalFile ("/private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short3s.wav");

        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s", when);
            for (int i = 0; i < ts.size(); ++i)
            {
                auto clips = ts[i].toMap()["clips"].toList();
                juce::String line;
                for (const auto& c : clips)
                {
                    auto m = c.toMap();
                    line << juce::String::formatted (" [%.1f..%.1f]",
                                                     m["start"].toDouble(), m["end"].toDouble());
                }
                qInfo ("   track %d:%s", i, line.isEmpty() ? " (empty)" : line.toRawUTF8());
            }
        };

        // 120bpm => 1 bar = 2s. Clips at bars 1, 3, 5, 7 on tracks 0..3.
        audioEngine.importFileAt (wav, -1, 0.0);    // track 0: [0..3]
        audioEngine.importFileAt (wav, -1, 4.0);    // track 1: [4..7]
        audioEngine.importFileAt (wav, -1, 8.0);    // track 2: [8..11]
        audioEngine.importFileAt (wav, -1, 12.0);   // track 3: [12..15]
        dump ("START");

        // Range: tracks 1..3, bars 3..15 => 4s..28s (the 24.00s in the screenshot)
        audioEngine.duplicateRange (1, 3, 4.0, 28.0);
        dump ("CMD+D on range (expect copies at 28..31, 32..35, 36..39)");

        // Trimming a set: one delta per edge, clamped by whichever member runs
        // out of source material first.
        {
            auto set = audioEngine.clipsInRange (1, 3, 4.0, 28.0);
            auto lim = audioEngine.clipSetTrimLimits (set);
            qInfo ("   set trim limits: startDelta [%.2f..%.2f]  endDelta [%.2f..%.2f]",
                   lim["minStartDelta"].toDouble(), lim["maxStartDelta"].toDouble(),
                   lim["minEndDelta"].toDouble(), lim["maxEndDelta"].toDouble());

            audioEngine.resizeClipsBy (set, 0.0, -1.0);      // pull every right edge in 1s
            dump ("TRIM SET right edge -1s (expect 4..6, 8..10, 12..14)");

            audioEngine.resizeClipsBy (set, 1.0, 0.0);       // push every left edge in 1s
            dump ("TRIM SET left edge +1s (expect 5..6, 9..10, 13..14)");

            // The clips are 3s of source starting at 0, so no left edge can go
            // back past its own start: the group refuses beyond the tightest.
            audioEngine.resizeClipsBy (set, -99.0, 0.0);
            dump ("TRIM SET left edge far back (expect clamped to 4..6, 8..10, 12..14)");
        }

        // Dragging one clip inside the range must take the whole range with it.
        auto inRange = audioEngine.clipsInRange (1, 3, 4.0, 28.0);
        {
            juce::String p; for (const auto& v : inRange) p << " " << v.toInt();
            qInfo ("   clips in range:%s   (expect 3 pairs: 1,0 2,0 3,0)", p.toRawUTF8());
        }

        // Drag left by 4s (bar 3 -> bar 1), same track.
        auto movedPairs = audioEngine.moveClipsBy (inRange, -4.0, 0);
        dump ("DRAG range content left 4s (expect 0..3, 4..7, 8..11 on tracks 1-3)");

        // Track delta clamps as a group: the lowest clip is already on the last
        // track, so the group can't descend — but the time delta still applies.
        auto p2 = audioEngine.moveClipsBy (movedPairs, 2.0, 1);
        dump ("DRAG down 1 track + right 2s (expect +2s, no track change)");

        // Room to move up: the whole group shifts a track.
        auto p3 = audioEngine.moveClipsBy (p2, 0.0, -1);
        dump ("DRAG up 1 track (expect the three clips on tracks 0,1,2)");

        // Pushing far left stops when the EARLIEST member reaches 0, keeping
        // the group's shape rather than piling them all up at zero.
        audioEngine.moveClipsBy (p3, -999.0, 0);
        dump ("DRAG far left (expect 0..3, 4..7, 8..11 — spacing kept)");
        return 0;
    }

    // A time range is a rectangle of time, silence included: copying it must
    // capture the gaps, and stamping it must replace the destination.
    if (QCoreApplication::arguments().contains ("--rangerecttest"))
    {
        const QUrl wav = QUrl::fromLocalFile ("/private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short3s.wav");

        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s", when);
            for (int i = 0; i < ts.size(); ++i)
            {
                auto clips = ts[i].toMap()["clips"].toList();
                juce::String line;
                for (const auto& c : clips)
                {
                    auto m = c.toMap();
                    line << juce::String::formatted (" [%.1f..%.1f]",
                                                     m["start"].toDouble(), m["end"].toDouble());
                }
                qInfo ("   track %d:%s", i, line.isEmpty() ? " (empty)" : line.toRawUTF8());
            }
        };

        // Two tracks: material at 0..3, a gap, then material at 20..23.
        audioEngine.importFileAt (wav, -1, 0.0);
        audioEngine.importFileAt (wav, 0, 20.0);
        audioEngine.addAudioTrack();
        audioEngine.importFileAt (wav, 1, 0.0);
        audioEngine.importFileAt (wav, 1, 20.0);
        dump ("START (clips at 0..3 and 20..23 on both tracks)");

        // The screenshot case: select the EMPTY gap 5..15 and hit Cmd+D. The
        // copy lands on 15..25 and must erase what's there.
        audioEngine.duplicateRange (0, 1, 5.0, 15.0);
        // 20..23 sits entirely inside the destination 15..25, so it goes
        // completely rather than being trimmed.
        dump ("CMD+D on empty range 5..15 (expect 20..23 erased)");

        // And a range holding material: copy 0..10, paste over 30 -> the clip
        // arrives with its original offset inside the rectangle.
        audioEngine.copyRange (0, 1, 0.0, 10.0);
        audioEngine.paste (0, 30.0);
        dump ("PASTE range 0..10 at 30 (expect a clip at 30..33 on both)");

        // Repeated pastes should lay material end to end: the caller parks the
        // playhead at start + clipboardSpanSeconds() after each one.
        {
            audioEngine.copyRange (0, 0, 0.0, 10.0);
            double at = 50.0;
            for (int i = 0; i < 3; ++i)
            {
                audioEngine.paste (0, at);
                at += audioEngine.clipboardSpanSeconds();
            }
            qInfo ("   span=%.1f, playhead would end at %.1f (expect 10.0 / 80.0)",
                   audioEngine.clipboardSpanSeconds(), at);
            dump ("PASTE x3 walking the playhead (expect 50..53, 60..63, 70..73)");
        }

        // Pasting that same rectangle over occupied space replaces it.
        audioEngine.importFileAt (wav, 0, 31.0);
        dump ("  (dropped an extra clip at 31..34 on track 0)");
        audioEngine.paste (0, 30.0);
        dump ("PASTE again at 30 (expect the 31..34 intruder gone)");
        return 0;
    }

    // When does the engine actually become playable? Logs the transitions so the
    // readiness gate can key off a real signal instead of a guessed delay.
    if (QCoreApplication::arguments().contains ("--readyprobe"))
    {
        audioEngine.attachDeviceProbe();
        audioEngine.setSilentForTesting();

        struct P : juce::Timer
        {
            AudioEngine* eng = nullptr;
            int n = 0;
            int lastBlocks = -1;
            int lastMidiIn = -1;
            double firstBlockAt = -1.0;

            void timerCallback() override
            {
                ++n;
                const double t = n * 0.05;
                const int blocks = eng->deviceCallbackBlocks();
                const int midiIn = eng->inputDevices().size();

                if (blocks > 0 && firstBlockAt < 0)
                {
                    firstBlockAt = t;
                    qInfo ("  t=%5.2fs  FIRST AUDIO CALLBACK (device is streaming)", t);
                }
                if (midiIn != lastMidiIn)
                {
                    qInfo ("  t=%5.2fs  input device list -> %d entries", t, midiIn);
                    lastMidiIn = midiIn;
                }
                if (blocks > 0 && lastBlocks <= 0)
                    lastBlocks = blocks;

                if (n >= 160)   // 8s
                {
                    qInfo ("  first audio callback at %.2fs, %d blocks total",
                           firstBlockAt, blocks);
                    juce::MessageManager::getInstance()->stopDispatchLoop();
                }
            }
        };

        P probe;
        probe.eng = &audioEngine;
        probe.startTimer (50);
        juce::MessageManager::getInstance()->runDispatchLoop();
        return 0;
    }

    // MIDI tracks: instrument attached, clips created, notes land where asked.
    if (QCoreApplication::arguments().contains ("--miditest"))
    {
        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s", when);
            for (int i = 0; i < ts.size(); ++i)
            {
                auto m = ts[i].toMap();
                juce::String line;
                for (const auto& cv : m["clips"].toList())
                {
                    auto c = cv.toMap();
                    line << juce::String::formatted (" %s[%.1f..%.1f]",
                                                     c["midi"].toBool() ? "MIDI" : "wave",
                                                     c["start"].toDouble(), c["end"].toDouble());
                    for (const auto& nv : c["notes"].toList())
                    {
                        auto n = nv.toMap();
                        line << juce::String::formatted (" (p%d %.2f..%.2f v%d)",
                                                         n["pitch"].toInt(), n["start"].toDouble(),
                                                         n["end"].toDouble(), n["velocity"].toInt());
                    }
                }
                qInfo ("   track %d '%s' kind=%s instrument='%s'%s", i,
                       m["name"].toString().toUtf8().constData(),
                       m["kind"].toString().toUtf8().constData(),
                       m["instrument"].toString().toUtf8().constData(),
                       line.isEmpty() ? " (no clips)" : line.toRawUTF8());
            }
        };

        audioEngine.addMidiTrack();
        dump ("ADD MIDI TRACK (expect kind=midi, instrument=4OSC)");

        const int t = audioEngine.tracks().size() - 1;
        audioEngine.addMidiClip (t, 4.0, 8.0);      // bars 3..7 at 120bpm
        dump ("ADD MIDI CLIP 4..12");

        // A C major triad on the beat: 60/64/67, one second each, at 5s.
        audioEngine.addNote (t, 0, 60, 5.0, 1.0, 100);
        audioEngine.addNote (t, 0, 64, 5.0, 1.0, 100);
        audioEngine.addNote (t, 0, 67, 5.0, 1.0, 100);
        audioEngine.addNote (t, 0, 72, 7.0, 2.0, 80);
        dump ("ADD 4 NOTES (expect pitches 60/64/67 at 5..6, 72 at 7..9)");

        audioEngine.removeNote (t, 0, 0);
        dump ("REMOVE note 0 (expect 3 notes left)");

        // A MIDI clip must survive the same moves a wave clip does.
        audioEngine.moveClip (t, 0, t, 20.0);
        dump ("MOVE clip to 20 (notes must move with it)");
        return 0;
    }

    // The device chain behind the bottom panel: what's on a track, its
    // parameters, and add/remove/reorder.
    if (QCoreApplication::arguments().contains ("--devicetest"))
    {
        auto chain = [&] (const char* when, int t)
        {
            juce::String line;
            for (const auto& dv : audioEngine.trackDevices (t))
            {
                auto d = dv.toMap();
                line << juce::String::formatted (" [%d]%s%s(%dp)",
                        d["index"].toInt(),
                        d["name"].toString().toUtf8().constData(),
                        d["isSynth"].toBool() ? "*" : "",
                        d["numParams"].toInt());
            }
            qInfo ("%-46s ->%s", when, line.isEmpty() ? " (empty chain)" : line.toRawUTF8());
        };

        audioEngine.addMidiTrack();
        const int t = audioEngine.tracks().size() - 1;
        chain ("MIDI track (expect just 4OSC*, the fader hidden)", t);

        audioEngine.addDevice (t, "reverb", 99);          // append
        audioEngine.addDevice (t, "delay", 99);
        chain ("+ reverb, + delay at the end", t);

        audioEngine.addDevice (t, "4bandEq", 1);          // between synth and reverb
        chain ("+ EQ inserted at slot 1", t);

        audioEngine.moveDevice (t, 3, 1);                 // delay to the front of the fx
        chain ("move delay 3 -> 1", t);

        audioEngine.removeDevice (t, 2);
        chain ("remove device 2", t);

        // Parameters, and setting one.
        auto params = audioEngine.deviceParameters (t, 0);
        qInfo ("   4OSC has %lld parameters; first five:", (long long) params.size());
        for (int i = 0; i < juce::jmin (5, (int) params.size()); ++i)
        {
            auto pm = params[i].toMap();
            qInfo ("      %-22s %.3f  '%s'",
                   pm["name"].toString().toUtf8().constData(),
                   pm["value"].toDouble(),
                   pm["text"].toString().toUtf8().constData());
        }

        if (! params.isEmpty())
        {
            audioEngine.setDeviceParameter (t, 0, 0, 0.75);
            auto after = audioEngine.deviceParameters (t, 0)[0].toMap();
            qInfo ("   after setting param 0 to 0.75: %.3f  '%s'",
                   after["value"].toDouble(),
                   after["text"].toString().toUtf8().constData());
        }

        // An audio track has no instrument, which the panel needs to show.
        audioEngine.addAudioTrack();
        chain ("audio track (expect empty chain)", audioEngine.tracks().size() - 1);
        return 0;
    }

    // Grouping: contiguity after grouping with a scrambled selection, rename,
    // ungroup, and the drag-the-group-together path (reusing moveTracksBy).
    if (QCoreApplication::arguments().contains ("--nametest"))
    {
        audioEngine.addAudioTrack();
        audioEngine.setTrackName (0, "  Vocals  ");   // must trim
        auto m = audioEngine.tracks()[0].toMap();
        qInfo ("NAMETEST: '%s' (expect 'Vocals', trimmed)",
               m["name"].toString().toUtf8().constData());
        return 0;
    }

    // Video import + linked track pair. importVideoFile is genuinely async
    // (an ffmpeg QProcess), so — unlike every other --xyztest here, which
    // runs synchronously and returns before app.exec() — this one has to
    // spin a real (if local, bounded) Qt event loop to let the async
    // completion callback actually run; there's no meaningful way to test
    // the real code path otherwise.
    if (QCoreApplication::arguments().contains ("--videotest"))
    {
        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s", when);
            for (int i = 0; i < ts.size(); ++i)
            {
                auto m = ts[i].toMap();
                juce::String line;
                for (const auto& cv : m["clips"].toList())
                {
                    auto c = cv.toMap();
                    line << juce::String::formatted (" [%.1f..%.1f linkId=%s%s]",
                                                     c["start"].toDouble(), c["end"].toDouble(),
                                                     c["linkId"].toString().isEmpty() ? "-" : "set",
                                                     c["kind"].toString().toUtf8().constData());
                }
                qInfo ("   track %d '%s' kind=%s%s", i,
                       m["name"].toString().toUtf8().constData(),
                       m["kind"].toString().toUtf8().constData(),
                       line.isEmpty() ? " (no clips)" : line.toRawUTF8());
            }
        };

        const QString testVideo = "/private/tmp/claude-501/-Users-tomastaraba-projekty/"
                                   "8f85da0a-cdc9-46e7-8a3f-f8d4584404cd/scratchpad/test_video.mp4";

        QEventLoop loop;
        QObject::connect (&audioEngine, &AudioEngine::tracksChanged, &loop, &QEventLoop::quit);
        QTimer::singleShot (10000, &loop, &QEventLoop::quit);   // safety net, not the expected path

        audioEngine.importVideoFile (QUrl::fromLocalFile (testVideo), -1, 0.0);
        loop.exec();

        dump ("AFTER importVideoFile (expect a movie track + a linked audio track, both ~4.0s)");
        qInfo ("   status: %s", audioEngine.status().toUtf8().constData());

        auto ts = audioEngine.tracks();
        qInfo ("VIDEOTEST track count: %lld (expect 2)", (long long) ts.size());

        // Both directions of linkedPartnerOf.
        auto partnerOfMovie = audioEngine.linkedPartnerOf (0, 0);
        auto partnerOfAudio = audioEngine.linkedPartnerOf (1, 0);
        qInfo ("VIDEOTEST linkedPartnerOf(movie 0,0) = [%s]  (expect [1, 0])",
               partnerOfMovie.isEmpty() ? "empty!" :
                   QString ("%1, %2").arg (partnerOfMovie[0].toInt()).arg (partnerOfMovie[1].toInt())
                       .toUtf8().constData());
        qInfo ("VIDEOTEST linkedPartnerOf(audio 1,0) = [%s]  (expect [0, 0])",
               partnerOfAudio.isEmpty() ? "empty!" :
                   QString ("%1, %2").arg (partnerOfAudio[0].toInt()).arg (partnerOfAudio[1].toInt())
                       .toUtf8().constData());

        // Dragging the audio clip should carry the movie clip with it.
        audioEngine.moveClip (1, 0, 1, 10.0);
        dump ("AFTER moveClip(audio, ->10.0s) (expect BOTH clips now start at 10.0)");

        // Dragging the movie clip should carry the audio clip with it.
        audioEngine.moveMovieClip (0, 3.0);
        dump ("AFTER moveMovieClip(->3.0s) (expect BOTH clips now start at 3.0)");

        // Unlink, then confirm moving one no longer drags the other.
        audioEngine.unlinkClips (0, 0);
        qInfo ("VIDEOTEST linkedPartnerOf(movie 0,0) after unlink = %lld entries (expect 0)",
               (long long) audioEngine.linkedPartnerOf (0, 0).size());

        audioEngine.moveMovieClip (0, 20.0);
        dump ("AFTER unlink + moveMovieClip(->20.0s) (expect ONLY the movie clip moved)");
        return 0;
    }

    // Filmstrip thumbnails. Calls VideoThumbnailImageProvider::requestImage
    // directly — the same C++ method QML's image:// URL resolves to — rather
    // than routing through a real QQuickImageEngine, so this tests the exact
    // logic without needing a full QML context.
    if (QCoreApplication::arguments().contains ("--filmstriptest"))
    {
        const juce::File testVideo ("/private/tmp/claude-501/-Users-tomastaraba-projekty/"
                                     "8f85da0a-cdc9-46e7-8a3f-f8d4584404cd/scratchpad/test_video.mp4");
        const int token = audioEngine.fileToken (testVideo);

        VideoThumbnailImageProvider provider (&audioEngine);

        auto checkImage = [] (const char* when, const QImage& img)
        {
            int opaquePixels = 0;
            for (int y = 0; y < img.height() && opaquePixels == 0; ++y)
                for (int x = 0; x < img.width(); ++x)
                    if (qAlpha (img.pixel (x, y)) > 10) { ++opaquePixels; break; }

            qInfo ("%s: %dx%d, non-blank=%s", when, img.width(), img.height(),
                   opaquePixels > 0 ? "true" : "false (blank fallback!)");
        };

        // A normal request: 4s video, a moderate width.
        QSize size;
        QImage strip = provider.requestImage (QString ("%1/%2/%3").arg (token).arg (4000).arg (300),
                                              &size, QSize());
        checkImage ("FILMSTRIPTEST normal request (expect ~342x64, non-blank=true)", strip);

        // Malformed id (wrong field count) — must fall back to blank, not crash.
        QImage bad1 = provider.requestImage ("not-enough-fields", &size, QSize());
        checkImage ("FILMSTRIPTEST malformed id (expect non-blank=false)", bad1);

        // Unknown token — must fall back to blank, not crash.
        QImage bad2 = provider.requestImage (QString ("999999/4000/300"), &size, QSize());
        checkImage ("FILMSTRIPTEST unknown token (expect non-blank=false)", bad2);

        // A very wide request — confirm the kMaxThumbnails cap actually caps
        // the work (not asserting the exact width, just that it completes in
        // a bounded time and returns something sane).
        QImage wide = provider.requestImage (QString ("%1/%2/%3").arg (token).arg (4000).arg (5000),
                                             &size, QSize());
        checkImage ("FILMSTRIPTEST very wide request, capped (expect non-blank=true)", wide);
        qInfo ("FILMSTRIPTEST capped width: %d (expect <= 60*114=6840)", wide.width());
        return 0;
    }

    if (QCoreApplication::arguments().contains ("--regiontest"))
    {
        auto dumpRegions = [&] (const char* when)
        {
            auto rs = audioEngine.musicalRegions();
            juce::String line;
            for (const auto& rv : rs)
            {
                auto m = rv.toMap();
                line << juce::String::formatted (" [%.1f..%.1f)", m["start"].toDouble(), m["end"].toDouble());
            }
            qInfo ("%s: %s", when, line.isEmpty() ? "(empty)" : line.toRawUTF8());
        };

        // A brand-new edit seeds the region node EMPTY (not absent) — so a new
        // project should already read as "opted in, nothing musical yet", the
        // opposite default from a legacy project with no node at all.
        qInfo ("REGIONTEST default frameRate: %.1f (expect 30.0)", audioEngine.frameRate());
        qInfo ("REGIONTEST new-project isMusical(5.0): %s (expect false)",
               audioEngine.isMusical (5.0) ? "true" : "false");
        dumpRegions ("REGIONTEST new-project regions");

        audioEngine.setFrameRate (24.0);
        qInfo ("REGIONTEST after setFrameRate(24): %.1f (expect 24.0)", audioEngine.frameRate());

        // Mark [2,6) musical, then [6,8) — touching at the boundary, so these
        // should MERGE into a single [2,8) region rather than staying two.
        audioEngine.setMusicalRegion (2.0, 6.0, true);
        audioEngine.setMusicalRegion (6.0, 8.0, true);
        dumpRegions ("REGIONTEST after marking [2,6) then [6,8) (expect ONE merged [2.0..8.0))");

        qInfo ("REGIONTEST boundary checks:"
               " isMusical(1.9)=%s(expect F) isMusical(2.0)=%s(expect T)"
               " isMusical(7.9)=%s(expect T) isMusical(8.0)=%s(expect F)",
               audioEngine.isMusical (1.9) ? "T" : "F",
               audioEngine.isMusical (2.0) ? "T" : "F",
               audioEngine.isMusical (7.9) ? "T" : "F",
               audioEngine.isMusical (8.0) ? "T" : "F");

        // Clear [3,4) out of the middle — should SPLIT the region into two.
        audioEngine.setMusicalRegion (3.0, 4.0, false);
        dumpRegions ("REGIONTEST after clearing [3,4) from the middle (expect TWO: [2.0..3.0) [4.0..8.0))");
        qInfo ("REGIONTEST split checks: isMusical(3.5)=%s(expect F) isMusical(2.5)=%s(expect T) isMusical(4.5)=%s(expect T)",
               audioEngine.isMusical (3.5) ? "T" : "F",
               audioEngine.isMusical (2.5) ? "T" : "F",
               audioEngine.isMusical (4.5) ? "T" : "F");

        // ---- save/load round trip ----
        const QString testName = "SPIKE_AUTOTEST_regions_delete_me";
        const bool saved = audioEngine.saveProjectAs (testName);
        qInfo ("REGIONTEST saveProjectAs: %s", saved ? "ok" : "FAILED");

        // Wreck in-memory state so reload is the only way to recover it.
        audioEngine.setMusicalRegion (0.0, 100.0, true);
        audioEngine.setFrameRate (60.0);

        const bool loaded = audioEngine.loadProject (testName);
        qInfo ("REGIONTEST loadProject: %s, frameRate after reload: %.1f (expect 24.0)",
               loaded ? "ok" : "FAILED", audioEngine.frameRate());
        dumpRegions ("REGIONTEST after reload (expect TWO: [2.0..3.0) [4.0..8.0), same as before save)");

        // ---- legacy-project default: no region node in the FILE at all ----
        // Simulate a project saved by a version of this app before musical
        // regions existed by stripping the node straight out of the saved
        // XML, then reloading. isMusical() must now read the WHOLE timeline
        // as musical, not "nothing" — that's the deliberate difference
        // between "node absent" (legacy) and "node present but empty/partial"
        // (this app's own new-project default).
        const auto projectFile = audioEngine.projectFileFor (testName);
        if (auto xml = juce::parseXML (projectFile))
        {
            if (auto* regionsElem = xml->getChildByName ("SPIKEMUSICALREGIONS"))
            {
                xml->removeChildElement (regionsElem, true);
                projectFile.replaceWithText (xml->toString());
                qInfo ("REGIONTEST stripped SPIKEMUSICALREGIONS from the saved file");
            }
            else
            {
                qInfo ("REGIONTEST FAILED: no SPIKEMUSICALREGIONS element found to strip");
            }
        }
        else
        {
            qInfo ("REGIONTEST FAILED: could not parse saved project XML");
        }

        const bool loadedLegacy = audioEngine.loadProject (testName);
        qInfo ("REGIONTEST loadProject (post-strip): %s", loadedLegacy ? "ok" : "FAILED");
        dumpRegions ("REGIONTEST legacy-load regions (expect (empty) — no node means no list either)");
        qInfo ("REGIONTEST legacy-load isMusical checks (ALL expect true, whole timeline musical):"
               " isMusical(0.0)=%s isMusical(3.5)=%s isMusical(1000.0)=%s",
               audioEngine.isMusical (0.0) ? "true" : "FALSE-EXPECTED-BUT-TRUE",
               audioEngine.isMusical (3.5) ? "true" : "FALSE-EXPECTED-BUT-TRUE",
               audioEngine.isMusical (1000.0) ? "true" : "FALSE-EXPECTED-BUT-TRUE");

        // ---- cleanup ----
        auto dir = audioEngine.projectFileFor (testName).getParentDirectory();
        audioEngine.projectFileFor (testName).deleteFile();
        dir.getChildFile ("lastProject.txt").deleteFile();
        qInfo ("REGIONTEST cleanup: removed %s and lastProject.txt",
               audioEngine.projectFileFor (testName).getFileName().toRawUTF8());
        return 0;
    }

    if (QCoreApplication::arguments().contains ("--plugintest"))
    {
        // Regression check first: scanning must not disturb the built-ins.
        auto beforeScan = audioEngine.availableDevices();
        int builtInsBefore = 0;
        for (const auto& v : beforeScan)
            if (! v.toMap()["external"].toBool())
                ++builtInsBefore;
        qInfo ("PLUGINTEST built-ins before scan: %d (expect 10)", builtInsBefore);

        qInfo ("PLUGINTEST scanning (real VST3/AU folders on this machine, may take a few seconds)...");
        audioEngine.scanForPlugins();
        qInfo ("PLUGINTEST scannedPluginCount: %d (expect > 0 on this machine)",
               audioEngine.scannedPluginCount());

        auto afterScan = audioEngine.availableDevices();
        int builtInsAfter = 0, externalCount = 0;
        QVariantMap firstEffect, firstInstrument, namedPick;
        for (const auto& v : afterScan)
        {
            auto m = v.toMap();
            if (m["external"].toBool())
            {
                ++externalCount;
                if (! m["isSynth"].toBool() && firstEffect.isEmpty())
                    firstEffect = m;
                if (m["isSynth"].toBool() && firstInstrument.isEmpty())
                    firstInstrument = m;
                // Prefer a plugin known to have both real parameters and a
                // real editor, so the test below actually exercises those
                // paths rather than landing on whatever alphabetically-first
                // effect happens to be a bare-bones utility with neither.
                if (namedPick.isEmpty() && m["name"].toString() == "OTT")
                    namedPick = m;
            }
            else
            {
                ++builtInsAfter;
            }
        }
        qInfo ("PLUGINTEST built-ins after scan: %d (expect still 10, unchanged)", builtInsAfter);
        qInfo ("PLUGINTEST scanned plugins listed: %d (expect == scannedPluginCount)", externalCount);

        // Instantiate + drive real parameters through the EXISTING
        // deviceParameters/setDeviceParameter path, unmodified by this phase
        // (proves generic te::Plugin* handling already covers ExternalPlugin).
        auto testWith = ! namedPick.isEmpty() ? namedPick
                       : ! firstEffect.isEmpty() ? firstEffect : firstInstrument;
        if (! testWith.isEmpty())
        {
            qInfo ("PLUGINTEST loading '%s' (%s, %s)%s",
                   testWith["name"].toString().toUtf8().constData(),
                   testWith["format"].toString().toUtf8().constData(),
                   testWith["manufacturer"].toString().toUtf8().constData(),
                   testWith["isSynth"].toBool() ? " [instrument]" : " [effect]");

            audioEngine.addAudioTrack();
            const int trackIdx = audioEngine.tracks().size() - 1;
            audioEngine.addDevice (trackIdx, testWith["type"].toString(), 99);

            auto devs = audioEngine.trackDevices (trackIdx);
            bool found = false;
            int devIndex = -1;
            for (const auto& dv : devs)
            {
                auto dm = dv.toMap();
                if (dm["name"].toString() == testWith["name"].toString())
                {
                    found = true;
                    devIndex = dm["index"].toInt();
                    qInfo ("PLUGINTEST trackDevices reports: name='%s' external=%s hasEditor=%s numParams=%d",
                           dm["name"].toString().toUtf8().constData(),
                           dm["external"].toBool() ? "true" : "false",
                           dm["hasEditor"].toBool() ? "true" : "false",
                           dm["numParams"].toInt());
                }
            }
            qInfo ("PLUGINTEST device landed on track: %s (expect true)", found ? "true" : "FALSE");
            if (found)
                qInfo ("PLUGINTEST debug: %s",
                       audioEngine.pluginDebugInfo (trackIdx, devIndex).toUtf8().constData());

            if (found)
            {
                auto params = audioEngine.deviceParameters (trackIdx, devIndex);
                qInfo ("PLUGINTEST parameter count: %d", (int) params.size());
                if (params.size() > 0)
                {
                    auto p0 = params[0].toMap();
                    const double before = p0["value"].toDouble();
                    const double target = before > 0.5 ? 0.1 : 0.9;
                    audioEngine.setDeviceParameter (trackIdx, devIndex, 0, target);
                    auto after0 = audioEngine.deviceParameters (trackIdx, devIndex)[0].toMap();
                    qInfo ("PLUGINTEST param0 '%s': %.3f -> requested %.3f -> actual %.3f (expect close to requested)",
                           p0["name"].toString().toUtf8().constData(),
                           before, target, after0["value"].toDouble());
                }

                // Real native editor window — opens a REAL OS window briefly (not
                // headless-safe to leave in a --shot regression sweep, which is
                // why this stays gated under --plugintest, run deliberately).
                const bool opened = audioEngine.openPluginEditor (trackIdx, devIndex);
                qInfo ("PLUGINTEST openPluginEditor: %s (expect true if hasEditor was true, else false)",
                       opened ? "true" : "false");
                audioEngine.closePluginEditor (trackIdx, devIndex);

                audioEngine.removeDevice (trackIdx, devIndex);
                auto devsAfterRemove = audioEngine.trackDevices (trackIdx);
                qInfo ("PLUGINTEST devices after removeDevice: %d (expect 0)", (int) devsAfterRemove.size());
            }

            audioEngine.deleteTracks ({ trackIdx });
        }
        else
        {
            qInfo ("PLUGINTEST no scanned plugin found on this machine to instantiate — "
                   "scan/list path still verified above, instantiation path untested here.");
        }

        // Cache persistence: a second scan should still find at least as many
        // (scanNextFile's dontRescanIfAlreadyInList means this is fast, not a
        // full rescan of every file).
        const int countAfterFirstScan = audioEngine.scannedPluginCount();
        audioEngine.scanForPlugins();
        qInfo ("PLUGINTEST second scan count: %d (expect >= %d, cache persisted)",
               audioEngine.scannedPluginCount(), countAfterFirstScan);

        return 0;
    }

    if (QCoreApplication::arguments().contains ("--notetest"))
    {
        auto dumpNotes = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            auto clip = ts[0].toMap()["clips"].toList()[0].toMap();
            qInfo ("%s", when);
            for (const auto& nv : clip["notes"].toList())
            {
                auto n = nv.toMap();
                qInfo ("   pitch=%d start=%.3f end=%.3f velocity=%d",
                       n["pitch"].toInt(), n["start"].toDouble(), n["end"].toDouble(), n["velocity"].toInt());
            }
        };

        audioEngine.addMidiTrack();
        audioEngine.addMidiClip (0, 0, 8);
        audioEngine.addNote (0, 0, 60, 1.0, 1.0, 100);   // pitch 60, [1.0..2.0), vel 100
        dumpNotes ("NOTETEST BEFORE (expect one note: pitch=60 start=1.000 end=2.000 velocity=100)");

        // Move: pitch 60->64, start 1.0->3.0. Length/velocity should be untouched.
        audioEngine.moveNote (0, 0, 0, 64, 3.0);
        dumpNotes ("NOTETEST after moveNote(pitch=64, start=3.0) "
                   "(expect pitch=64 start=3.000 end=4.000 velocity=100 -- length preserved)");

        // Resize: drag the end out to 3.75s (was 4.0), i.e. shorten by 0.25s.
        // Start/pitch/velocity should be untouched.
        audioEngine.resizeNote (0, 0, 0, 3.75);
        dumpNotes ("NOTETEST after resizeNote(newEnd=3.75) "
                   "(expect pitch=64 start=3.000 end=3.750 velocity=100)");

        // A degenerate resize (end <= start) must be rejected, not produce a
        // zero/negative-length note.
        audioEngine.resizeNote (0, 0, 0, 3.0);
        dumpNotes ("NOTETEST after resizeNote(newEnd=3.0, == start -- expect REJECTED, unchanged from above)");

        // Velocity.
        audioEngine.setNoteVelocity (0, 0, 0, 42);
        dumpNotes ("NOTETEST after setNoteVelocity(42) (expect velocity=42, everything else unchanged)");

        // Out-of-range velocity must clamp, not silently misbehave.
        audioEngine.setNoteVelocity (0, 0, 0, 999);
        dumpNotes ("NOTETEST after setNoteVelocity(999) (expect velocity=127, clamped)");

        // Bad indices must no-op, not crash.
        audioEngine.moveNote (0, 0, 99, 60, 0.0);
        audioEngine.resizeNote (5, 0, 0, 1.0);
        audioEngine.setNoteVelocity (0, 99, 0, 1);
        qInfo ("NOTETEST bad-index calls completed without crashing (expect this line to print)");

        // Undo round trip: moveNote/resizeNote/setNoteVelocity each open their
        // own transaction, same convention as addNote/removeNote.
        audioEngine.undo();   // undoes the clamped setNoteVelocity(999)->127
        dumpNotes ("NOTETEST after undo() (expect velocity=42 again)");

        return 0;
    }

    if (QCoreApplication::arguments().contains ("--grouptest"))
    {
        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s", when);
            for (int i = 0; i < ts.size(); ++i)
            {
                auto m = ts[i].toMap();
                qInfo ("   %d '%s' group='%s' (id %s)", i,
                       m["name"].toString().toUtf8().constData(),
                       m["groupName"].toString().toUtf8().constData(),
                       m["groupId"].toString().isEmpty() ? "none"
                           : m["groupId"].toString().left(8).toUtf8().constData());
            }
        };

        for (int i = 0; i < 5; ++i) audioEngine.addAudioTrack();
        dump ("START: 5 tracks");

        // Group tracks 0, 2, 4 (scattered) as "Drums".
        QVariantList sel; sel << 0 << 2 << 4;
        auto members = audioEngine.groupTracks (sel, "Drums");
        {
            juce::String idx; for (const auto& v : members) idx << " " << v.toInt();
            qInfo ("   groupTracks returned:%s (expect 3 contiguous indices)", idx.toRawUTF8());
        }
        dump ("AFTER group (expect 3 tracks contiguous, named Drums, 2 ungrouped)");

        audioEngine.renameGroupAt (members[0].toInt(), "Kit");
        dump ("AFTER rename to 'Kit' (all 3 members should show Kit)");

        // groupMembersOf from ANY member should return the same set.
        auto viaLast = audioEngine.groupMembersOf (members[members.size()-1].toInt());
        {
            juce::String idx; for (const auto& v : viaLast) idx << " " << v.toInt();
            qInfo ("   groupMembersOf(last member):%s (expect same 3)", idx.toRawUTF8());
        }

        // Drag the whole group by reusing moveTracksBy on its member set.
        auto moved = audioEngine.moveTracksBy (members, -1);
        {
            juce::String idx; for (const auto& v : moved) idx << " " << v.toInt();
            qInfo ("   moveTracksBy(group, -1):%s", idx.toRawUTF8());
        }
        dump ("AFTER dragging the group up by 1 (group stays together)");

        audioEngine.ungroupTracks (members);
        dump ("AFTER ungroup (expect groupId empty on all)");
        return 0;
    }

    // Render/bounce round trip. Renders a known slice of the test audio to a
    // scratch WAV, then shells out to ffprobe (already used elsewhere on this
    // machine for audio inspection) to check the file that came out actually
    // has the duration/format asked for — "renderToFile returned true" alone
    // wouldn't catch a truncated or silent render.
    if (QCoreApplication::arguments().contains ("--rendertest"))
    {
        audioEngine.loadTestAudio();       // track 0, 150.1s of real content

        const QString outPath = "/tmp/spike_rendertest.wav";
        QFile::remove (outPath);

        audioEngine.setExportBitDepth (24);
        audioEngine.setExportNormalizeToCeiling (false);

        const bool ok = audioEngine.renderToFile (outPath, 0.0, 5.0);   // exactly 5s
        qInfo ("RENDERTEST renderToFile(0..5s) returned %s (expect true)",
               ok ? "true" : "false");

        QFileInfo fi (outPath);
        qInfo ("RENDERTEST file exists=%s size=%lld bytes (expect true, >0)",
               fi.exists() ? "true" : "false", (long long) fi.size());

        // ffprobe reports back duration/sample_rate/channels/bits_per_sample as
        // "key=value" lines with -show_entries; parse those rather than the
        // human-readable default output.
        QProcess probe;
        probe.start ("ffprobe", { "-v", "quiet", "-show_entries",
                                  "format=duration:stream=sample_rate,channels,bits_per_sample",
                                  "-of", "default=noprint_wrappers=1", outPath });
        probe.waitForFinished (5000);
        const QString report = QString::fromUtf8 (probe.readAllStandardOutput());
        qInfo ("RENDERTEST ffprobe report (expect duration~5.0, sample_rate=44100, "
               "channels=2, bits_per_sample=24):\n%s", report.toUtf8().constData());

        // A second render at 32-bit, whole-edit (both sentinel args negative).
        audioEngine.setExportBitDepth (32);
        const QString outPath2 = "/tmp/spike_rendertest_full.wav";
        QFile::remove (outPath2);
        const bool ok2 = audioEngine.renderToFile (outPath2, -1.0, -1.0);
        qInfo ("RENDERTEST whole-edit 32-bit render returned %s (expect true)",
               ok2 ? "true" : "false");

        QProcess probe2;
        probe2.start ("ffprobe", { "-v", "quiet", "-show_entries",
                                   "format=duration:stream=bits_per_sample",
                                   "-of", "default=noprint_wrappers=1", outPath2 });
        probe2.waitForFinished (5000);
        qInfo ("RENDERTEST whole-edit ffprobe (expect duration~150.1, bits_per_sample=32):\n%s",
               QString::fromUtf8 (probe2.readAllStandardOutput()).toUtf8().constData());

        QFile::remove (outPath);
        QFile::remove (outPath2);
        return 0;
    }

    // Save/load round trip. Uses an obviously-a-test project name and cleans
    // up everything it writes to ~/Documents/Spike Projects/ afterward — that
    // folder is the user's real one, not scratch space.
    if (QCoreApplication::arguments().contains ("--savetest"))
    {
        const QUrl wav = QUrl::fromLocalFile ("/private/tmp/claude-501/-Users-tomastaraba-projekty/896c2f08-c5f0-4a27-9e29-3d47cd5bc0cf/scratchpad/short3s.wav");
        const QString testName = "SPIKE_AUTOTEST_delete_me";

        auto dump = [&] (const char* when)
        {
            auto ts = audioEngine.tracks();
            qInfo ("%s", when);
            for (int i = 0; i < ts.size(); ++i)
            {
                auto m = ts[i].toMap();
                juce::String line;
                for (const auto& cv : m["clips"].toList())
                {
                    auto c = cv.toMap();
                    line << juce::String::formatted (" [%.1f..%.1f]",
                                                     c["start"].toDouble(), c["end"].toDouble());
                }
                qInfo ("   %d '%s' kind=%s%s", i,
                       m["name"].toString().toUtf8().constData(),
                       m["kind"].toString().toUtf8().constData(),
                       line.isEmpty() ? "" : line.toRawUTF8());
            }
        };

        audioEngine.importFileAt (wav, -1, 2.0);
        audioEngine.setTrackName (0, "Kept Name");
        audioEngine.addMidiTrack();
        audioEngine.setBpm (140.0);
        dump ("BEFORE save");

        const bool saved = audioEngine.saveProjectAs (testName);
        qInfo ("saveProjectAs: %s  dirty after save: %s",
               saved ? "ok" : "FAILED", audioEngine.debugState().toRawUTF8());

        auto listed = audioEngine.recentProjects();
        bool found = false;
        for (const auto& n : listed) if (n == testName) found = true;
        qInfo ("recentProjects contains it: %s", found ? "yes" : "NO");

        // Wreck the in-memory state so loading is the only way to recover it.
        audioEngine.deleteTracks ({ 0 });
        audioEngine.addAudioTrack();
        audioEngine.setBpm (200.0);
        dump ("AFTER wrecking the in-memory state");

        const bool loaded = audioEngine.loadProject (testName);
        qInfo ("loadProject: %s, bpm after load: %.1f (expect 140.0)",
               loaded ? "ok" : "FAILED", audioEngine.bpm());
        dump ("AFTER reload (expect Kept Name + wave clip [2..5], and a MIDI track)");

        // ---- cleanup: this folder is the user's real project folder ----
        auto dir = audioEngine.projectFileFor (testName).getParentDirectory();
        audioEngine.projectFileFor (testName).deleteFile();
        dir.getChildFile ("lastProject.txt").deleteFile();
        qInfo ("cleanup: removed %s and lastProject.txt",
               audioEngine.projectFileFor (testName).getFileName().toRawUTF8());
        return 0;
    }

    if (QCoreApplication::arguments().contains ("--devices"))
    {
        qInfo ("%s", audioEngine.deviceReport().toRawUTF8());
        return 0;
    }

    if (QCoreApplication::arguments().contains ("--mutecheck"))
    {
        audioEngine.loadTestAudio();
        audioEngine.setSilentForTesting();
        qInfo ("MUTE CHECK (no playback): %s", audioEngine.silenceReport().toRawUTF8());
        qInfo ("state: %s", audioEngine.debugState().toRawUTF8());
        return 0;
    }

    // ---- READINESS PROBE (--probe-ready) ----
    // Loads the file then polls what the clip would play from, every 100ms, for
    // 10s. Never calls play(), so it is completely silent. The point is to see
    // what changes at the ~5-6s mark that makes playback viable.
    if (QCoreApplication::arguments().contains ("--probe-ready"))
    {
        audioEngine.loadTestAudio();
        audioEngine.setSilentForTesting();

        struct ReadyProbe : juce::Timer
        {
            AudioEngine* eng = nullptr;
            int n = 0;
            juce::String last;
            void timerCallback() override
            {
                ++n;
                auto now = eng->readinessReport();
                if (now != last)   // only log transitions, so changes stand out
                {
                    qInfo ("  t=%5.1fs  %s", n * 0.1, now.toRawUTF8());
                    last = now;
                }
                if (n >= 100)
                {
                    qInfo ("  (10s elapsed, no further changes)");
                    juce::MessageManager::getInstance()->stopDispatchLoop();
                }
            }
        };

        ReadyProbe probe;
        probe.eng = &audioEngine;
        probe.startTimer (100);
        juce::MessageManager::getInstance()->runDispatchLoop();
        return 0;
    }

    if (QCoreApplication::arguments().contains ("--nogui"))
    {
        qInfo ("spike: CONTROL RUN — JUCE owns the loop, Qt event loop unused");

        // Polls every 10ms so the exact position where playback freezes is
        // captured to ~half a millisecond instead of being blurred by
        // 1-second sampling. That resolution is what distinguishes an
        // integer/binary boundary (identical sample every run) from a buffer
        // running dry (jitters run to run).
        struct Probe : juce::Timer
        {
            AudioEngine* eng = nullptr;
            int ticks = 0;              // 10ms each
            double lastPos = -1.0;
            int frozenFor = 0;
            bool reported = false;
            int loadAtTick = 20;        // set from SPIKE_LOAD_DELAY_S
            int playAtTick = 100;       // loadAtTick + SPIKE_PLAY_DELAY_S
            double posAtPlay = 0.0;

            void timerCallback() override
            {
                ++ticks;

                if (ticks % 50 == 0)
                    qInfo ("  -- t=%.1fs --", ticks / 100.0);

                if (ticks == loadAtTick)
                {
                    eng->loadTestAudio();

                    // SPIKE_LEVEL selects how output is silenced, to separate
                    // "track muted" from "merely very quiet".
                    const auto level = qEnvironmentVariable ("SPIKE_LEVEL", "mute");
                    if (level == "mute")       eng->setSilentForTesting();      // mute + -100dB
                    else if (level == "-100")  eng->setSafeAudibleLevel (-100.0f); // unmuted, -100dB
                    else                       eng->setSafeAudibleLevel (-18.0f);  // unmuted, audible
                    qInfo ("  LEVEL MODE: %s", level.toUtf8().constData());
                    return;
                }
                if (ticks == playAtTick)
                {
                    qInfo ("  loaded at %.1fs, pressing play %.1fs after load (%.1fs after start)",
                           loadAtTick / 100.0, (playAtTick - loadAtTick) / 100.0, playAtTick / 100.0);
                    eng->togglePlay();
                    posAtPlay = eng->rawPositionSeconds();
                    return;
                }
                if (ticks < playAtTick + 1) return;

                const double pos = eng->rawPositionSeconds();

                if (pos == lastPos)
                {
                    if (++frozenFor == 30 && ! reported) // frozen for ~300ms
                    {
                        reported = true;
                        qInfo ("  FROZE at %.6f s  =>  %.1f samples @44100,  %.1f samples @48000",
                               pos, pos * 44100.0, pos * 48000.0);
                        qInfo ("  state: %s", eng->debugState().toRawUTF8());
                    }
                }
                else
                {
                    frozenFor = 0;
                    lastPos = pos;
                }

                if (ticks >= playAtTick + 1000) // 10s of playback
                {
                    const double advanced = pos - posAtPlay;
                    qInfo ("  RESULT: advanced %.2fs over 10s  => realtimeRatio=%.3f%s",
                           advanced, advanced / 10.0, reported ? "  (FROZE)" : "  (never froze)");
                    juce::MessageManager::getInstance()->stopDispatchLoop();
                }
            }
        };

        audioEngine.attachDeviceProbe();
        Probe probe;
        probe.eng = &audioEngine;
        probe.loadAtTick = qMax (5, (int) (qEnvironmentVariable ("SPIKE_LOAD_DELAY_S", "0.2").toDouble() * 100));
        probe.playAtTick = probe.loadAtTick + qMax (1, (int) (qEnvironmentVariable ("SPIKE_PLAY_DELAY_S", "1").toDouble() * 100));
        probe.startTimer (10);

        juce::MessageManager::getInstance()->runDispatchLoop();
        return 0;
    }

    // The ONLY place output is unmuted. AudioEngine starts silent (see its
    // constructor), so every mode that returns before this point — every probe,
    // test and headless run above — is physically incapable of making noise,
    // whether or not it remembers to ask for it.
    //
    // --silent keeps a GUI run quiet; --quiet uses the old -18 dB pad;
    // --selftest drives playback unattended so it stays muted.
    {
        const auto args = QCoreApplication::arguments();

        // WHITELIST, not a blacklist. Output is raised only for a bare
        // interactive launch (no arguments at all), or when --audible is asked
        // for explicitly. ANY other flag keeps it muted.
        //
        // The previous version listed the modes to mute, so every flag I forgot
        // to add — --shot most of all, which gets run constantly — came out at
        // unity gain into someone's headphones. A list of things to silence is
        // only as good as my memory; a list of things to unmute is not.
        const bool bareLaunch = args.size() <= 1;
        const bool audible = (bareLaunch || args.contains ("--audible"))
                             && ! args.contains ("--silent");
        const float db = args.contains ("--quiet") ? -18.0f : 0.0f;

        // Routes through applyStartupAudibility (not setSafeAudibleLevel/
        // setSilentForTesting directly) so the choice is remembered: opening a
        // saved project later reapplies THIS session's audibility instead of
        // trusting whatever master volume happened to be saved in the file.
        audioEngine.applyStartupAudibility (audible, db);

        // Say it out loud at startup, so "why can't I hear anything" (or the
        // reverse) is answerable from the log instead of by experiment.
        qInfo ("spike: output %s", audible
                   ? (args.contains ("--quiet") ? "AUDIBLE (-18 dB pad)" : "AUDIBLE (unity)")
                   : "MUTED");

        // Reopen whatever was last worked on. Gated on bareLaunch specifically
        // (no flags at all) rather than "not this one flag I thought of" — the
        // same lesson as the audibility whitelist above. --shot and friends
        // aren't main.cpp early-returns, they're QML-Timer-driven, so without
        // this every screenshot test taken after the FIRST real save would
        // silently auto-load that leftover project instead of its own
        // deterministic setup, and a real launch could inherit test state.
        if (bareLaunch && audioEngine.loadMostRecentProjectIfAny())
            qInfo ("spike: reopened last project");
    }

    QQmlApplicationEngine qmlEngine;
    qmlEngine.rootContext()->setContextProperty ("audioEngine", &audioEngine);
    // Ownership transfers to qmlEngine.
    qmlEngine.addImageProvider (QStringLiteral ("waveform"), new WaveformImageProvider (&audioEngine));
    qmlEngine.addImageProvider (QStringLiteral ("videothumb"), new VideoThumbnailImageProvider (&audioEngine));
    qmlEngine.load (QUrl::fromLocalFile (QStringLiteral (SPIKE_QML_DIR "/Main.qml")));

    if (qmlEngine.rootObjects().isEmpty())
    {
        qCritical ("QML failed to load");
        return 1;
    }

    // Pump JUCE's message queue from Qt's loop. The guard matters: Qt can
    // deliver a timeout while a previous dispatch is still unwinding, and
    // re-entering JUCE's dispatch loop from inside itself is not safe.
    //
    // SPIKE_PUMP=0 disables this, to test the hypothesis that on macOS both
    // frameworks already share the same CFRunLoop and no pumping is required.
    const bool usePump = qEnvironmentVariable ("SPIKE_PUMP", "1") != "0";
    const int pumpIntervalMs = qEnvironmentVariable ("SPIKE_PUMP_MS", "8").toInt();
    const int pumpDispatchMs = qEnvironmentVariable ("SPIKE_PUMP_DISPATCH", "1").toInt();

    QTimer jucePump;
    static bool pumping = false;
    static int dispatchMs = pumpDispatchMs;
    QObject::connect (&jucePump, &QTimer::timeout, []
    {
        if (pumping)
            return;

        pumping = true;
        if (auto* mm = juce::MessageManager::getInstanceWithoutCreating())
            mm->runDispatchLoopUntil (dispatchMs);
        pumping = false;
    });

    if (usePump)
        jucePump.start (pumpIntervalMs);

    qInfo ("spike: pump %s (every %dms, dispatch %dms => ~%d%% of message thread)",
           usePump ? "ON" : "OFF", pumpIntervalMs, pumpDispatchMs,
           usePump ? (100 * pumpDispatchMs / qMax (1, pumpIntervalMs)) : 0);

    return app.exec();
}
