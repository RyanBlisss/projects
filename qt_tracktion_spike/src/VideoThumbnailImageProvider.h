#pragma once

#include <QQuickImageProvider>

class AudioEngine;

// Renders a filmstrip (a horizontal strip of evenly-spaced frame thumbnails)
// for a movie clip on demand, so the timeline never has to hold decoded video
// itself — same idea as WaveformImageProvider, one level up in cost. Requests
// look like "image://videothumb/<fileToken>/<durationMs>/<widthPx>" — every
// field the provider needs is IN the id (same reasoning as the waveform
// provider: no track/clip index lookup that could go stale, and '/' rather
// than a symbol like '|', which QUrl silently percent-encodes when it parses
// the source string QML builds — that mismatch cost real debugging time on
// the waveform provider before landing there, no reason to relearn it here).
//
// Unlike the waveform provider (one AudioFormatReader pass, effectively free),
// this one spawns a real `ffmpeg` process per request — one call per
// clip/zoom-bucket, sampling frames via an fps filter rather than one
// subprocess per thumbnail, but still real disk I/O and process-spawn cost.
// Synchronous for v1: movie clips can't be resized/trimmed (reference-only,
// see AudioEngine::importVideoFile), so this only actually runs once per clip
// plus on major zoom changes, not continuously — a brief stall in that
// specific moment is a reasonable v1 trade against the complexity of a proper
// QQuickAsyncImageProvider background-thread version.
class VideoThumbnailImageProvider : public QQuickImageProvider
{
public:
    explicit VideoThumbnailImageProvider (AudioEngine* engine);

    QImage requestImage (const QString& id, QSize* size, const QSize& requestedSize) override;

private:
    AudioEngine* audioEngine = nullptr;
};
