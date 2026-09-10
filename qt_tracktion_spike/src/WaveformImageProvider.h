#pragma once

#include <QQuickImageProvider>

class AudioEngine;

// Renders a min/max-peaks waveform for a wave clip on demand, so the timeline
// never has to hold decoded audio itself. Requests look like
// "image://waveform/<fileToken>|<sourceOffsetMs>|<lengthMs>|<widthPx>" — every
// field the provider needs is IN the id, rather than looked up by track/clip
// index, so a stale index elsewhere in the app can't hand back the wrong
// picture for this one.
class WaveformImageProvider : public QQuickImageProvider
{
public:
    explicit WaveformImageProvider (AudioEngine* engine);

    QImage requestImage (const QString& id, QSize* size, const QSize& requestedSize) override;

private:
    AudioEngine* audioEngine = nullptr;
};
