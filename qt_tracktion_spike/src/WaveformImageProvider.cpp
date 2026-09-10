#include "WaveformImageProvider.h"
#include "AudioEngine.h"

#include <QDebug>
#include <QPainter>

namespace
{
    // Fixed generation height: QML stretches it vertically to fit the clip's
    // actual pixel height, which is a cheap, artifact-free scale (amplitude
    // data, not a time axis — no aliasing risk the way horizontal stretch
    // would have).
    constexpr int kImageHeight = 64;
    constexpr int kMaxChannels = 8;
}

WaveformImageProvider::WaveformImageProvider (AudioEngine* engine)
    : QQuickImageProvider (QQuickImageProvider::Image),
      audioEngine (engine)
{
}

QImage WaveformImageProvider::requestImage (const QString& id, QSize* size, const QSize&)
{
    QImage blank (1, kImageHeight, QImage::Format_ARGB32_Premultiplied);
    blank.fill (Qt::transparent);
    if (size != nullptr)
        *size = blank.size();

    if (audioEngine == nullptr)
        return blank;

    // "<fileToken>/<sourceOffsetMs>/<lengthMs>/<widthPx>" — '/' rather than a
    // symbol like '|', which QUrl silently percent-encodes to %7C when the
    // source string is parsed; the id this provider receives is that already-
    // encoded form, not the literal string QML built, and splitting on the
    // wrong character produced a valid-looking but always-blank image with no
    // visible error until this warning was added.
    const auto parts = id.split ('/');
    if (parts.size() != 4)
    {
        qWarning() << "WaveformImageProvider: malformed request id" << id;
        return blank;
    }

    bool ok = true;
    const int token          = parts[0].toInt (&ok);
    const qint64 offsetMs    = ok ? parts[1].toLongLong (&ok) : 0;
    const qint64 lengthMs    = ok ? parts[2].toLongLong (&ok) : 0;
    const int widthPx        = ok ? parts[3].toInt (&ok) : 0;

    if (! ok || widthPx <= 0 || lengthMs <= 0)
    {
        // A silent blank here previously masked a QML-side bug (a NaN field
        // from a stale property reference) for long enough that it looked
        // like waveforms simply didn't work. Loud now on purpose.
        qWarning() << "WaveformImageProvider: unusable request id" << id
                   << "ok=" << ok << "widthPx=" << widthPx << "lengthMs=" << lengthMs;
        return blank;
    }

    const auto file = audioEngine->fileForToken (token);
    if (! file.existsAsFile())
    {
        qWarning() << "WaveformImageProvider: no file for token" << token << "(id" << id << ")";
        return blank;
    }

    auto reader = audioEngine->openReaderFor (file);
    if (reader == nullptr || reader->numChannels == 0)
        return blank;

    QImage img (widthPx, kImageHeight, QImage::Format_ARGB32_Premultiplied);
    img.fill (Qt::transparent);

    const double sampleRate = reader->sampleRate;
    const int64_t offsetSamples = (int64_t) (offsetMs / 1000.0 * sampleRate);
    const int64_t lengthSamples = (int64_t) (lengthMs / 1000.0 * sampleRate);
    const int numCh = juce::jmin (kMaxChannels, (int) reader->numChannels);

    QPainter painter (&img);
    painter.setPen (QPen (QColor (255, 255, 255, 190), 1.0));

    const double centreY = kImageHeight / 2.0;

    // Column boundaries computed from the running total rather than a fixed
    // per-column sample count, so 300 columns over an odd sample length don't
    // drift and leave a gap (or overlap) at the end.
    for (int x = 0; x < widthPx; ++x)
    {
        const int64_t colStart = offsetSamples
                                 + (int64_t) ((double) x / widthPx * lengthSamples);
        const int64_t colEnd   = offsetSamples
                                 + (int64_t) ((double) (x + 1) / widthPx * lengthSamples);
        const int64_t colLen   = juce::jmax ((int64_t) 1, colEnd - colStart);

        juce::Range<float> levels[kMaxChannels];
        reader->readMaxLevels (colStart, colLen, levels, numCh);

        float peak = 0.0f;
        for (int ch = 0; ch < numCh; ++ch)
            peak = juce::jmax (peak, std::abs (levels[ch].getStart()),
                               std::abs (levels[ch].getEnd()));
        peak = juce::jlimit (0.0f, 1.0f, peak);

        const double half = peak * centreY;
        if (half < 0.5)
            continue;   // silence: leave the column transparent

        painter.drawLine (QPointF (x + 0.5, centreY - half),
                          QPointF (x + 0.5, centreY + half));
    }

    painter.end();

    if (size != nullptr)
        *size = img.size();

    return img;
}
