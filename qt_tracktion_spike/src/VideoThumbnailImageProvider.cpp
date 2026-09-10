#include "VideoThumbnailImageProvider.h"
#include "AudioEngine.h"

#include <QDebug>
#include <QDir>
#include <QPainter>
#include <QProcess>
#include <QTemporaryDir>

namespace
{
    constexpr int kCellHeight = 64;              // matches WaveformImageProvider's height
    constexpr int kCellWidth  = 114;             // ~16:9 at that height
    constexpr int kMaxThumbnails = 60;           // no silently-unbounded ffmpeg work
}

VideoThumbnailImageProvider::VideoThumbnailImageProvider (AudioEngine* engine)
    : QQuickImageProvider (QQuickImageProvider::Image),
      audioEngine (engine)
{
}

QImage VideoThumbnailImageProvider::requestImage (const QString& id, QSize* size, const QSize&)
{
    QImage blank (kCellWidth, kCellHeight, QImage::Format_ARGB32_Premultiplied);
    blank.fill (Qt::transparent);
    if (size != nullptr)
        *size = blank.size();

    if (audioEngine == nullptr)
        return blank;

    // "<fileToken>/<durationMs>/<widthPx>"
    const auto parts = id.split ('/');
    if (parts.size() != 3)
    {
        qWarning() << "VideoThumbnailImageProvider: malformed request id" << id;
        return blank;
    }

    bool ok = true;
    const int token       = parts[0].toInt (&ok);
    const qint64 durationMs = ok ? parts[1].toLongLong (&ok) : 0;
    const int widthPx     = ok ? parts[2].toInt (&ok) : 0;

    if (! ok || widthPx <= 0 || durationMs <= 0)
    {
        qWarning() << "VideoThumbnailImageProvider: unusable request id" << id
                   << "ok=" << ok << "widthPx=" << widthPx << "durationMs=" << durationMs;
        return blank;
    }

    const auto file = audioEngine->fileForToken (token);
    if (! file.existsAsFile())
    {
        qWarning() << "VideoThumbnailImageProvider: no file for token" << token << "(id" << id << ")";
        return blank;
    }

    const int count = juce::jlimit (1, kMaxThumbnails,
                                    (int) juce::roundToInt ((double) widthPx / kCellWidth));
    const double durationSec = durationMs / 1000.0;

    QTemporaryDir tmpDir;
    if (! tmpDir.isValid())
    {
        qWarning() << "VideoThumbnailImageProvider: couldn't create a temp dir";
        return blank;
    }

    const QString pattern = tmpDir.filePath ("thumb_%03d.png");
    const QString filePath = QString::fromStdString (file.getFullPathName().toStdString());

    QProcess proc;
    proc.setProgram ("ffmpeg");
    proc.setArguments ({
        "-y", "-i", filePath,
        "-vf", QString ("fps=%1/%2,scale=%3:%4")
                   .arg (count).arg (durationSec, 0, 'f', 3).arg (kCellWidth).arg (kCellHeight),
        "-vframes", QString::number (count),
        "-f", "image2", pattern
    });
    proc.start();
    proc.waitForFinished (10000);   // frame-only extraction, not a full transcode — bounded wait is fine

    QImage strip (count * kCellWidth, kCellHeight, QImage::Format_ARGB32_Premultiplied);
    strip.fill (Qt::transparent);

    QPainter painter (&strip);
    int framesRead = 0;

    for (int i = 1; i <= count; ++i)
    {
        const QString framePath = tmpDir.filePath (QString ("thumb_%1.png").arg (i, 3, 10, QChar ('0')));
        QImage frame (framePath);
        if (frame.isNull())
            continue;

        painter.drawImage ((i - 1) * kCellWidth, 0, frame);
        ++framesRead;
    }

    painter.end();

    if (framesRead == 0)
    {
        qWarning() << "VideoThumbnailImageProvider: ffmpeg produced no frames for" << filePath
                   << "exitCode=" << proc.exitCode()
                   << "stderr=" << QString::fromUtf8 (proc.readAllStandardError()).left (300);
        return blank;
    }

    if (size != nullptr)
        *size = strip.size();

    return strip;
}
