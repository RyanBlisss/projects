#pragma once

#include <juce_audio_processors/juce_audio_processors.h>
#include <juce_audio_utils/juce_audio_utils.h>
#include <juce_gui_extra/juce_gui_extra.h>

#include "PluginProcessor.h"

//==============================================================================
class DarkKnobLookAndFeel : public juce::LookAndFeel_V4
{
public:
    DarkKnobLookAndFeel();

    void drawRotarySlider (juce::Graphics&, int x, int y, int width, int height,
                           float sliderPosProportional, float rotaryStartAngle,
                           float rotaryEndAngle, juce::Slider&) override;

    void drawButtonBackground (juce::Graphics&, juce::Button&, const juce::Colour& backgroundColour,
                               bool shouldDrawButtonAsHighlighted, bool shouldDrawButtonAsDown) override;

    // JUCE's default title bar painter re-shapes the title text via CoreText
    // on every single call — since the app uses a custom (non-native) title
    // bar, that means EVERY repaint anywhere in the window (e.g. the
    // waveform's 30Hz playhead animation) pays that cost. Cache it as a
    // bitmap instead; it only needs to be regenerated when the title or
    // window width actually changes.
    void drawDocumentWindowTitleBar (juce::DocumentWindow&, juce::Graphics&, int w, int h,
                                     int titleSpaceX, int titleSpaceW, const juce::Image* icon,
                                     bool drawTitleTextOnLeft) override;

private:
    juce::Image cachedTitleBarImage;
    juce::String cachedTitleText;
    int cachedTitleBarWidth = 0, cachedTitleBarHeight = 0;
};

//==============================================================================
// Waveform view + click/drag-to-seek scrub bar for the currently loaded preview track.
class WaveformSeekBar : public juce::Component,
                        private juce::ChangeListener
{
public:
    WaveformSeekBar (MasteringSuiteAudioProcessor& proc, juce::AudioFormatManager& fm);
    ~WaveformSeekBar() override;

    void setFile (const juce::File& file);
    void clear();
    void updatePlayhead(); // called from the editor's UI timer

    void paint (juce::Graphics&) override;
    void mouseDown (const juce::MouseEvent&) override;
    void mouseDrag (const juce::MouseEvent&) override;

private:
    void changeListenerCallback (juce::ChangeBroadcaster*) override;
    void seekToMouseX (int x);

    MasteringSuiteAudioProcessor& processor;
    juce::AudioThumbnailCache thumbnailCache { 8 };
    juce::AudioThumbnail thumbnail;
    juce::File currentFile;
};

//==============================================================================
class MasteringSuiteAudioProcessorEditor;

// One row in the playlist panel: track name, status, click-to-select, remove button.
class PlaylistRowComponent : public juce::Component
{
public:
    PlaylistRowComponent();

    void update (int rowIndex, const juce::String& name, const juce::String& status,
                bool selected, bool removable, juce::Colour statusColour);

    void paint (juce::Graphics&) override;
    void resized() override;
    void mouseUp (const juce::MouseEvent&) override;

    std::function<void (int)> onSelect;
    std::function<void (int)> onRemove;

private:
    juce::Label nameLabel, statusLabel;
    juce::TextButton removeButton { "x" };
    int row = -1;
    bool isSelected = false;
};

//==============================================================================
// Simple vertical stack of PlaylistRowComponents inside a Viewport — small
// playlists don't need ListBox-style row virtualisation.
class PlaylistPanel : public juce::Component
{
public:
    explicit PlaylistPanel (MasteringSuiteAudioProcessorEditor& editor);

    void refresh();
    void resized() override;
    void paint (juce::Graphics&) override;

private:
    MasteringSuiteAudioProcessorEditor& editorRef;
    juce::Viewport viewport;
    juce::Component content;
    juce::OwnedArray<PlaylistRowComponent> rows;
};

//==============================================================================
class MasteringSuiteAudioProcessorEditor : public juce::AudioProcessorEditor,
                                            public juce::FileDragAndDropTarget,
                                            private juce::Timer
{
public:
    explicit MasteringSuiteAudioProcessorEditor (MasteringSuiteAudioProcessor&);
    ~MasteringSuiteAudioProcessorEditor() override;

    void paint (juce::Graphics&) override;
    void resized() override;

    bool isInterestedInFileDrag (const juce::StringArray& files) override;
    void fileDragEnter (const juce::StringArray& files, int x, int y) override;
    void fileDragExit (const juce::StringArray& files) override;
    void filesDropped (const juce::StringArray& files, int x, int y) override;

    MasteringSuiteAudioProcessor& getAudioProcessor() { return audioProcessor; }

    // Called by PlaylistRowComponent callbacks.
    void selectQueueEntry (int index);
    void removeQueueEntry (int index);

    struct LabelledKnob
    {
        juce::Slider slider { juce::Slider::RotaryHorizontalVerticalDrag, juce::Slider::TextBoxBelow };
        juce::Label title;
    };

private:
    void timerCallback() override;
    void setStatus (const juce::String& text);
    void updateTransportButtonText();
    void startMasterCurrent();
    void startMasterAll();
    void addFilesToPlaylist (const juce::Array<juce::File>& files, PlaylistManager::InsertMode mode);
    void refreshPlaylistUI();

    MasteringSuiteAudioProcessor& audioProcessor;
    DarkKnobLookAndFeel darkLookAndFeel;

    LabelledKnob driveKnob, airKnob, ceilingKnob;
    std::unique_ptr<juce::AudioProcessorValueTreeState::SliderAttachment> driveAttachment;
    std::unique_ptr<juce::AudioProcessorValueTreeState::SliderAttachment> airAttachment;
    std::unique_ptr<juce::AudioProcessorValueTreeState::SliderAttachment> ceilingAttachment;

    juce::Label titleLabel;
    juce::Label dropZoneLabel;
    WaveformSeekBar waveformSeekBar;
    juce::TextButton prevButton { "<<" };
    juce::TextButton playButton { "Play" };
    juce::TextButton nextButton { ">>" };
    PlaylistPanel playlistPanel;
    juce::TextButton masterFileButton { "Master File" };
    juce::TextButton masterAllButton { "Master All" };
    juce::TextButton revealButton { "Reveal in Finder" };
    juce::ProgressBar progressBar;
    juce::Label statusLabel;

    double renderProgressValue = 0.0;
    bool isDragOver = false;
    bool isStandaloneApp = false;
    bool wasPlayingLastFrame = false;

    juce::File lastRevealFile;

    JUCE_DECLARE_NON_COPYABLE_WITH_LEAK_DETECTOR (MasteringSuiteAudioProcessorEditor)
};
