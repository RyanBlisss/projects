#pragma once

#include <juce_audio_processors/juce_audio_processors.h>
#include <juce_audio_utils/juce_audio_utils.h>
#include <juce_gui_extra/juce_gui_extra.h>

#include "PluginEditor.h"    // reuse DarkKnobLookAndFeel
#include "PluginProcessor.h"

#include <set>

//==============================================================================
// A DAW-style track name: single click selects/focuses it, double click edits
// it inline (like renaming a track). Committing fires onCommitted (read
// getText()); a plain click fires onClicked.
class EditableRowLabel : public juce::Label
{
public:
    EditableRowLabel()
    {
        setEditable (false, false, false); // we drive editing manually on double click
        onTextChange = [this] { if (onCommitted) onCommitted(); };
    }

    std::function<void()> onClicked;
    std::function<void()> onCommitted;

    void mouseUp (const juce::MouseEvent& e) override
    {
        if (! isBeingEdited() && ! e.mouseWasDraggedSinceMouseDown())
        {
            if (e.getNumberOfClicks() >= 2)
                showEditor();
            else if (onClicked)
                onClicked();
        }

        juce::Label::mouseUp (e);
    }
};

//==============================================================================
// One row in the left panel's stems list: name, status, group assignment,
// mute/solo, remove. Supports cmd-click multi-selection (for grouping) and a
// right-click context menu, distinct from a plain click (which focuses it).
class ShellStemRowComponent : public juce::Component
{
public:
    ShellStemRowComponent();

    void update (int rowIndex, const juce::String& name, const juce::String& status,
                bool focused, bool multiSelected, bool mute, bool solo, bool removable,
                int groupIndex, const juce::StringArray& groupNames, juce::Colour trackColour);

    void paint (juce::Graphics&) override;
    void resized() override;
    void mouseUp (const juce::MouseEvent&) override;

    std::function<void (int)> onSelect;         // plain click: focus this stem
    std::function<void (int)> onToggleSelect;   // cmd-click: toggle multi-selection
    std::function<void (int)> onContextMenu;    // right-click
    std::function<void (int)> onRemove;
    std::function<void (int, bool)> onToggleMute;
    std::function<void (int, bool)> onToggleSolo;
    std::function<void (int, int)> onAssignGroup; // (row, groupIndex; -1 = none)
    std::function<void (int)> onNewGroup;         // (row) create a group from the selection

private:
    juce::Label nameLabel, statusLabel;
    juce::TextButton groupButton;
    juce::TextButton muteButton { "M" };
    juce::TextButton soloButton { "S" };
    juce::TextButton removeButton { "x" };
    juce::StringArray groupNamesForMenu;
    juce::Colour colour;
    int row = -1;
    int currentGroupIndex = -1;
    bool isFocused = false;
    bool isMultiSelected = false;
};

//==============================================================================
// One row in the left panel's groups list: name, gain, mute/solo, remove. A
// group is focusable (a plain click focuses it so the centre knobs edit its
// own settings), so it behaves like a stem or the main track.
class GroupRowComponent : public juce::Component
{
public:
    GroupRowComponent();

    void update (int groupIndex, const juce::String& name, bool focused,
                float gainDb, bool mute, bool solo, juce::Colour trackColour);

    void paint (juce::Graphics&) override;
    void resized() override;
    void mouseUp (const juce::MouseEvent&) override;

    std::function<void (int)> onSelect; // focus this group
    std::function<void (int)> onRemove;
    std::function<void (int, bool)> onToggleMute;
    std::function<void (int, bool)> onToggleSolo;
    std::function<void (int, float)> onGainChanged;
    std::function<void (int, juce::String)> onRename;

private:
    EditableRowLabel nameLabel;
    juce::Slider gainSlider { juce::Slider::LinearHorizontal, juce::Slider::NoTextBox };
    juce::TextButton muteButton { "M" };
    juce::TextButton soloButton { "S" };
    juce::TextButton removeButton { "x" };
    juce::Colour colour;
    int row = -1;
    bool isFocused = false;
};

//==============================================================================
// One row in the right panel's song queue — same shape as PluginEditor's
// PlaylistRowComponent but decoupled via callbacks (no hard editor reference)
// so it can be reused from this separate editor class.
class ShellSongRowComponent : public juce::Component
{
public:
    ShellSongRowComponent();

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
// The Standalone-only 16:9 workstation shell: left = current song + its stems
// + transport, center = the 3 mastering knobs for whichever item is focused,
// right = the song queue + Master All. A VST3 host never sees this — it gets
// the plain single-file MasteringSuiteAudioProcessorEditor instead, unchanged.
class StandaloneShellEditor : public juce::AudioProcessorEditor,
                              public juce::FileDragAndDropTarget,
                              private juce::Timer
{
public:
    explicit StandaloneShellEditor (MasteringSuiteAudioProcessor&);
    ~StandaloneShellEditor() override;

    void paint (juce::Graphics&) override;
    void resized() override;
    bool keyPressed (const juce::KeyPress&) override;

    bool isInterestedInFileDrag (const juce::StringArray& files) override;
    void fileDragEnter (const juce::StringArray& files, int x, int y) override;
    void fileDragExit (const juce::StringArray& files) override;
    void filesDropped (const juce::StringArray& files, int x, int y) override;

    struct LabelledKnob
    {
        juce::Slider slider { juce::Slider::RotaryHorizontalVerticalDrag, juce::Slider::TextBoxBelow };
        juce::Label title;
    };

private:
    void timerCallback() override;
    void refreshAll();
    void setStatus (const juce::String& text);
    void updateTransportButtonText();
    void startMasterCurrent();
    void startMasterAll();
    void showSettingsMenu();
    void showLoudnessSettingsDialog();
    void createSongFromStems (const juce::Array<juce::File>& files);
    void addStemFiles (const juce::Array<juce::File>& files);
    void createGroupFromSelection (int fallbackStem = -1);
    void showStemContextMenu (int stemRow);
    void layoutLeftPanelList();

    MasteringSuiteAudioProcessor& audioProcessor;
    DarkKnobLookAndFeel darkLookAndFeel;

    juce::Label titleLabel;
    juce::TextButton settingsButton { "..." };

    // ---- left panel: current song, its stems, transport ----
    juce::Component leftPanel;
    EditableRowLabel songTitleLabel;
    juce::Viewport stemsViewport;
    juce::Component stemsContent;
    juce::OwnedArray<ShellStemRowComponent> stemRows;
    juce::Label groupsHeaderLabel;
    juce::OwnedArray<GroupRowComponent> groupRows;
    juce::TextButton addStemButton { "+ Add Stem" };
    WaveformSeekBar seekBar;
    juce::TextButton prevButton { "<<" };
    juce::TextButton playButton { "Play" };
    juce::TextButton nextButton { ">>" };

    // ---- center panel: knobs for whichever item is focused ----
    juce::Component centerPanel;
    juce::Label focusedItemLabel;
    juce::Label infoLabel;
    LabelledKnob driveKnob, airKnob, ceilingKnob;
    std::unique_ptr<juce::AudioProcessorValueTreeState::SliderAttachment> driveAttachment;
    std::unique_ptr<juce::AudioProcessorValueTreeState::SliderAttachment> airAttachment;
    std::unique_ptr<juce::AudioProcessorValueTreeState::SliderAttachment> ceilingAttachment;
    juce::Label fxPlaceholderLabel;

    // ---- right panel: song queue + Master All ----
    juce::Component rightPanel;
    juce::Viewport playlistViewport;
    juce::Component playlistContent;
    juce::OwnedArray<ShellSongRowComponent> songRows;
    juce::TextButton masterFileButton { "Master File" };
    juce::TextButton masterAllButton { "Master All" };
    juce::TextButton revealButton { "Reveal in Finder" };
    juce::ProgressBar progressBar;
    juce::Label statusLabel;

    std::set<int> selectedStems; // cmd-click multi-selection, for grouping
    double renderProgressValue = 0.0;
    bool isDragOver = false;
    bool wasPlayingLastFrame = false;
    juce::File lastRevealFile;
    juce::File currentMixPreviewFile; // combined-stems mix, kept fresh by MixAnalysisJob

    JUCE_DECLARE_NON_COPYABLE_WITH_LEAK_DETECTOR (StandaloneShellEditor)
};
