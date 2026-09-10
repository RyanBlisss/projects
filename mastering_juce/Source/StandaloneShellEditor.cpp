#include "StandaloneShellEditor.h"
#include <cmath>

// Track lanes are tall enough to hold a name, mix controls, and an FX chain.
static constexpr int kTrackRowHeight = 116;
static constexpr int kTrackHeaderBand = 26; // top strip holding name + controls

namespace ShellColours
{
    static const juce::Colour background   { 0xff15161a };
    static const juce::Colour panel        { 0xff1e1f25 };
    static const juce::Colour track        { 0xff35363f };
    static const juce::Colour rowBg        { 0xff23242b };
    static const juce::Colour accent       { 0xffff7a3d };
    static const juce::Colour text         { 0xffe8e8ec };
    static const juce::Colour textDim      { 0xff9a9aa5 };
    static const juce::Colour errorColour  { 0xffe05252 };
    static const juce::Colour successColour { 0xff6fcf7a };

    // Per-track accent colours, DAW-style — assigned by row index so each
    // stem/group reads as its own coloured track lane.
    inline juce::Colour trackColour (int index)
    {
        static const juce::Colour palette[] = {
            juce::Colour (0xff5b9bd5), juce::Colour (0xffed7d31), juce::Colour (0xff70ad47),
            juce::Colour (0xffffc000), juce::Colour (0xff9e6bd8), juce::Colour (0xff4bbfb0),
            juce::Colour (0xffe0607e), juce::Colour (0xff8fb03e)
        };
        return palette[((index % 8) + 8) % 8];
    }
}

//==============================================================================
ShellStemRowComponent::ShellStemRowComponent()
{
    // Labels intercept mouse clicks by default (for double-click-to-edit),
    // which silently ate clicks meant for the row's own mouseUp (click to
    // focus this stem) — let clicks pass through to the row instead.
    nameLabel.setInterceptsMouseClicks (false, false);
    nameLabel.setFont (juce::Font (juce::FontOptions (13.0f)));
    nameLabel.setColour (juce::Label::textColourId, ShellColours::text);
    addAndMakeVisible (nameLabel);

    statusLabel.setInterceptsMouseClicks (false, false);
    statusLabel.setFont (juce::Font (juce::FontOptions (10.5f)));
    statusLabel.setJustificationType (juce::Justification::centredRight);
    addAndMakeVisible (statusLabel);

    muteButton.setClickingTogglesState (true);
    muteButton.setWantsKeyboardFocus (false);
    muteButton.setColour (juce::TextButton::buttonOnColourId, ShellColours::errorColour);
    muteButton.onClick = [this] { if (onToggleMute) onToggleMute (row, muteButton.getToggleState()); };
    addAndMakeVisible (muteButton);

    soloButton.setClickingTogglesState (true);
    soloButton.setWantsKeyboardFocus (false);
    soloButton.setColour (juce::TextButton::buttonOnColourId, juce::Colour (0xffe0c040));
    soloButton.onClick = [this] { if (onToggleSolo) onToggleSolo (row, soloButton.getToggleState()); };
    addAndMakeVisible (soloButton);

    groupButton.setWantsKeyboardFocus (false);
    groupButton.setColour (juce::TextButton::buttonColourId, ShellColours::track);
    groupButton.onClick = [this]
    {
        juce::PopupMenu menu;
        menu.addItem (1, "No group", true, currentGroupIndex == -1);
        menu.addSeparator();
        for (int i = 0; i < groupNamesForMenu.size(); ++i)
            menu.addItem (100 + i, groupNamesForMenu[i], true, currentGroupIndex == i);
        menu.addSeparator();
        menu.addItem (2, "New group from selection...");

        menu.showMenuAsync (juce::PopupMenu::Options().withTargetComponent (&groupButton),
            [this] (int result)
            {
                if (result == 1)
                {
                    if (onAssignGroup) onAssignGroup (row, -1);
                }
                else if (result == 2)
                {
                    if (onNewGroup) onNewGroup (row);
                }
                else if (result >= 100)
                {
                    if (onAssignGroup) onAssignGroup (row, result - 100);
                }
            });
    };
    addAndMakeVisible (groupButton);

    removeButton.setWantsKeyboardFocus (false);
    removeButton.onClick = [this] { if (onRemove) onRemove (row); };
    addAndMakeVisible (removeButton);
}

namespace
{
    juce::String abbreviateGroupName (const juce::String& name)
    {
        // "Group 3" -> "G3" so each group's tag stays distinct in the narrow
        // per-stem button; any other custom name falls back to its first chars.
        if (name.startsWithIgnoreCase ("Group "))
        {
            auto suffix = name.substring (6).trim();
            if (suffix.containsOnly ("0123456789") && suffix.isNotEmpty())
                return "G" + suffix;
        }
        return name.length() <= 4 ? name : name.substring (0, 4);
    }

    // Draws the reserved FX-chain strip inside a track lane: an inset panel with
    // a few empty slots — the space each track's own effects will fill later.
    void paintFxPlaceholder (juce::Graphics& g, juce::Rectangle<int> area)
    {
        if (area.getHeight() < 12)
            return;

        auto f = area.toFloat().reduced (1.0f);
        g.setColour (ShellColours::background.withAlpha (0.55f));
        g.fillRoundedRectangle (f, 4.0f);
        g.setColour (ShellColours::track.withAlpha (0.8f));
        g.drawRoundedRectangle (f, 4.0f, 1.0f);

        auto label = area.reduced (7, 5).removeFromTop (14);
        g.setColour (ShellColours::textDim.withAlpha (0.7f));
        g.setFont (juce::Font (juce::FontOptions (10.0f, juce::Font::bold)));
        g.drawText ("FX CHAIN", label, juce::Justification::topLeft);

        // A couple of empty slot outlines to signal "effects go here".
        auto slots = area.reduced (7).withTrimmedTop (18);
        if (slots.getHeight() >= 16)
        {
            int slotW = juce::jmin (78, slots.getWidth());
            int slotH = juce::jmin (22, slots.getHeight());
            g.setColour (ShellColours::track.withAlpha (0.7f));
            for (int i = 0; i < 3; ++i)
            {
                juce::Rectangle<int> slot (slots.getX() + i * (slotW + 6), slots.getY(), slotW, slotH);
                if (slot.getRight() > slots.getRight())
                    break;
                g.drawRoundedRectangle (slot.toFloat(), 3.0f, 1.0f);
            }
        }
    }
}

void ShellStemRowComponent::update (int rowIndex, const juce::String& name, const juce::String& status,
                                    bool focused, bool multiSelected, bool mute, bool solo, bool removable,
                                    int groupIndex, const juce::StringArray& groupNames, juce::Colour trackColour)
{
    row = rowIndex;
    colour = trackColour;
    nameLabel.setText (name, juce::dontSendNotification);
    statusLabel.setText (status, juce::dontSendNotification);
    muteButton.setToggleState (mute, juce::dontSendNotification);
    soloButton.setToggleState (solo, juce::dontSendNotification);
    removeButton.setEnabled (removable);
    isFocused = focused;
    isMultiSelected = multiSelected;

    currentGroupIndex = groupIndex;
    groupNamesForMenu = groupNames;
    groupButton.setButtonText (groupIndex >= 0 && groupIndex < groupNames.size()
                                 ? abbreviateGroupName (groupNames[groupIndex])
                                 : juce::String ("--"));

    repaint();
}

void ShellStemRowComponent::paint (juce::Graphics& g)
{
    auto r = getLocalBounds().toFloat().reduced (2.0f, 1.5f);

    // The track lane: a raised row with the track's colour down the left edge —
    // the "track-looking thing" a DAW shows per track.
    g.setColour (isFocused ? ShellColours::rowBg.brighter (0.15f) : ShellColours::rowBg);
    g.fillRoundedRectangle (r, 5.0f);

    g.setColour (colour);
    g.fillRoundedRectangle (r.getX(), r.getY(), 4.0f, r.getHeight(), 2.0f);

    // FX-chain area, below the header band — reserved space each track's own
    // effects will live in (built in a later stage).
    auto fx = getLocalBounds().reduced (3);
    fx.removeFromLeft (6);
    fx.removeFromTop (kTrackHeaderBand + 2);
    paintFxPlaceholder (g, fx);

    if (isFocused)
    {
        g.setColour (ShellColours::accent);
        g.drawRoundedRectangle (r, 5.0f, 1.4f);
    }
    else if (isMultiSelected)
    {
        g.setColour (ShellColours::accent.withAlpha (0.7f));
        g.drawRoundedRectangle (r, 5.0f, 1.4f);
    }
}

void ShellStemRowComponent::resized()
{
    auto b = getLocalBounds().reduced (3);
    b.removeFromLeft (6); // clear the colour stripe
    auto header = b.removeFromTop (kTrackHeaderBand);
    removeButton.setBounds (header.removeFromRight (20));
    soloButton.setBounds (header.removeFromRight (24));
    muteButton.setBounds (header.removeFromRight (24));
    groupButton.setBounds (header.removeFromRight (36));
    statusLabel.setBounds (header.removeFromRight (54));
    nameLabel.setBounds (header.reduced (2, 0));
}

void ShellStemRowComponent::mouseUp (const juce::MouseEvent& e)
{
    for (auto* c : { (juce::Component*) &muteButton, (juce::Component*) &soloButton,
                     (juce::Component*) &groupButton, (juce::Component*) &removeButton })
        if (c->getBounds().contains (e.getPosition()))
            return;

    if (e.mods.isPopupMenu())
    {
        if (onContextMenu) onContextMenu (row);
    }
    else if (e.mods.isCommandDown())
    {
        if (onToggleSelect) onToggleSelect (row);
    }
    else if (onSelect)
    {
        onSelect (row);
    }
}

//==============================================================================
GroupRowComponent::GroupRowComponent()
{
    nameLabel.setFont (juce::Font (juce::FontOptions (12.0f, juce::Font::bold)));
    nameLabel.setColour (juce::Label::textColourId, ShellColours::text);
    nameLabel.onClicked = [this] { if (onSelect) onSelect (row); };
    nameLabel.onCommitted = [this] { if (onRename) onRename (row, nameLabel.getText()); };
    addAndMakeVisible (nameLabel);

    gainSlider.setRange (-24.0, 12.0, 0.1);
    gainSlider.setDoubleClickReturnValue (true, 0.0);
    gainSlider.onValueChange = [this] { if (onGainChanged) onGainChanged (row, (float) gainSlider.getValue()); };
    addAndMakeVisible (gainSlider);

    muteButton.setClickingTogglesState (true);
    muteButton.setWantsKeyboardFocus (false);
    muteButton.setColour (juce::TextButton::buttonOnColourId, ShellColours::errorColour);
    muteButton.onClick = [this] { if (onToggleMute) onToggleMute (row, muteButton.getToggleState()); };
    addAndMakeVisible (muteButton);

    soloButton.setClickingTogglesState (true);
    soloButton.setWantsKeyboardFocus (false);
    soloButton.setColour (juce::TextButton::buttonOnColourId, juce::Colour (0xffe0c040));
    soloButton.onClick = [this] { if (onToggleSolo) onToggleSolo (row, soloButton.getToggleState()); };
    addAndMakeVisible (soloButton);

    removeButton.setWantsKeyboardFocus (false);
    removeButton.onClick = [this] { if (onRemove) onRemove (row); };
    addAndMakeVisible (removeButton);
}

void GroupRowComponent::update (int groupIndex, const juce::String& name, bool focused,
                                float gainDb, bool mute, bool solo, juce::Colour trackColour)
{
    row = groupIndex;
    colour = trackColour;
    if (! nameLabel.isBeingEdited())
        nameLabel.setText (name, juce::dontSendNotification);
    gainSlider.setValue (gainDb, juce::dontSendNotification);
    muteButton.setToggleState (mute, juce::dontSendNotification);
    soloButton.setToggleState (solo, juce::dontSendNotification);
    isFocused = focused;
    repaint();
}

void GroupRowComponent::paint (juce::Graphics& g)
{
    auto r = getLocalBounds().toFloat().reduced (2.0f, 1.5f);

    // Same track-lane look as a stem (same height too), so a group reads as
    // just another track — with a slightly stronger colour wash so it's
    // recognisable as the parent of the stems nested under it.
    g.setColour (isFocused ? ShellColours::rowBg.brighter (0.18f) : ShellColours::rowBg.brighter (0.06f));
    g.fillRoundedRectangle (r, 5.0f);

    g.setColour (colour);
    g.fillRoundedRectangle (r.getX(), r.getY(), 4.0f, r.getHeight(), 2.0f);
    g.setColour (colour.withAlpha (0.10f));
    g.fillRoundedRectangle (r, 5.0f);

    auto fx = getLocalBounds().reduced (3);
    fx.removeFromLeft (6);
    fx.removeFromTop (kTrackHeaderBand + 2);
    paintFxPlaceholder (g, fx);

    if (isFocused)
    {
        g.setColour (ShellColours::accent);
        g.drawRoundedRectangle (r, 5.0f, 1.4f);
    }
}

void GroupRowComponent::resized()
{
    auto b = getLocalBounds().reduced (3);
    b.removeFromLeft (6); // clear the colour stripe
    auto header = b.removeFromTop (kTrackHeaderBand);
    removeButton.setBounds (header.removeFromRight (20));
    soloButton.setBounds (header.removeFromRight (24));
    muteButton.setBounds (header.removeFromRight (24));
    gainSlider.setBounds (header.removeFromRight (64));
    nameLabel.setBounds (header.reduced (2, 0));
}

void GroupRowComponent::mouseUp (const juce::MouseEvent& e)
{
    for (auto* c : { (juce::Component*) &muteButton, (juce::Component*) &soloButton,
                     (juce::Component*) &removeButton })
        if (c->getBounds().contains (e.getPosition()))
            return;

    if (onSelect)
        onSelect (row);
}

//==============================================================================
ShellSongRowComponent::ShellSongRowComponent()
{
    // See ShellStemRowComponent — labels default to intercepting clicks
    // (for double-click-to-edit), which silently ate clicks meant to select
    // this song row.
    nameLabel.setInterceptsMouseClicks (false, false);
    nameLabel.setFont (juce::Font (juce::FontOptions (13.0f)));
    nameLabel.setColour (juce::Label::textColourId, ShellColours::text);
    addAndMakeVisible (nameLabel);

    statusLabel.setInterceptsMouseClicks (false, false);
    statusLabel.setFont (juce::Font (juce::FontOptions (11.0f)));
    statusLabel.setJustificationType (juce::Justification::centredRight);
    addAndMakeVisible (statusLabel);

    removeButton.setWantsKeyboardFocus (false);
    removeButton.onClick = [this] { if (onRemove) onRemove (row); };
    addAndMakeVisible (removeButton);
}

void ShellSongRowComponent::update (int rowIndex, const juce::String& name, const juce::String& status,
                                    bool selected, bool removable, juce::Colour statusColour)
{
    row = rowIndex;
    nameLabel.setText (name, juce::dontSendNotification);
    statusLabel.setText (status, juce::dontSendNotification);
    statusLabel.setColour (juce::Label::textColourId, statusColour);
    removeButton.setEnabled (removable);
    isSelected = selected;
    repaint();
}

void ShellSongRowComponent::paint (juce::Graphics& g)
{
    if (isSelected)
    {
        g.setColour (ShellColours::accent.withAlpha (0.18f));
        g.fillRoundedRectangle (getLocalBounds().toFloat().reduced (1.0f), 4.0f);
    }

    g.setColour (ShellColours::track);
    g.drawLine (0.0f, (float) getHeight() - 1.0f, (float) getWidth(), (float) getHeight() - 1.0f);
}

void ShellSongRowComponent::resized()
{
    auto b = getLocalBounds().reduced (4);
    removeButton.setBounds (b.removeFromRight (24));
    statusLabel.setBounds (b.removeFromRight (80));
    nameLabel.setBounds (b);
}

void ShellSongRowComponent::mouseUp (const juce::MouseEvent& e)
{
    if (! removeButton.getBounds().contains (e.getPosition()) && onSelect)
        onSelect (row);
}

//==============================================================================
static void setupShellKnob (juce::Component& parent, StandaloneShellEditor::LabelledKnob& knob,
                            const juce::String& name, const juce::String& suffix)
{
    knob.slider.setSliderStyle (juce::Slider::RotaryHorizontalVerticalDrag);
    knob.slider.setTextBoxStyle (juce::Slider::TextBoxBelow, false, 80, 20);
    knob.slider.setTextValueSuffix (suffix);
    knob.slider.setRotaryParameters (juce::MathConstants<float>::pi * 1.2f,
                                     juce::MathConstants<float>::pi * 2.8f, true);
    parent.addAndMakeVisible (knob.slider);

    knob.title.setText (name, juce::dontSendNotification);
    knob.title.setJustificationType (juce::Justification::centred);
    knob.title.setFont (juce::Font (juce::FontOptions (14.0f, juce::Font::bold)));
    parent.addAndMakeVisible (knob.title);
}

StandaloneShellEditor::StandaloneShellEditor (MasteringSuiteAudioProcessor& p)
    : juce::AudioProcessorEditor (&p), audioProcessor (p), seekBar (p, p.getFormatManager()),
      progressBar (renderProgressValue)
{
    setLookAndFeel (&darkLookAndFeel);
    juce::LookAndFeel::setDefaultLookAndFeel (&darkLookAndFeel);

    setWantsKeyboardFocus (true);

    titleLabel.setText ("MASTERING SUITE", juce::dontSendNotification);
    titleLabel.setFont (juce::Font (juce::FontOptions (20.0f, juce::Font::bold)));
    titleLabel.setColour (juce::Label::textColourId, ShellColours::text);
    addAndMakeVisible (titleLabel);

    settingsButton.onClick = [this] { showSettingsMenu(); };
    settingsButton.setWantsKeyboardFocus (false);
    addAndMakeVisible (settingsButton);

    // ---- left panel ----
    addAndMakeVisible (leftPanel);

    songTitleLabel.setText ("No song loaded", juce::dontSendNotification);
    songTitleLabel.setFont (juce::Font (juce::FontOptions (16.0f, juce::Font::bold)));
    songTitleLabel.setColour (juce::Label::textColourId, ShellColours::text);
    songTitleLabel.setTooltip ("Click to focus the master; double-click to rename the song");
    songTitleLabel.onClicked = [this] { audioProcessor.setFocusedMain(); refreshAll(); };
    songTitleLabel.onCommitted = [this]
    {
        audioProcessor.getPlaylist().setSongName (audioProcessor.getPlaylist().getCurrentIndex(),
                                                  songTitleLabel.getText());
    };
    leftPanel.addAndMakeVisible (songTitleLabel);

    stemsViewport.setViewedComponent (&stemsContent, false);
    stemsViewport.setScrollBarsShown (true, false);
    leftPanel.addAndMakeVisible (stemsViewport);

    // The GROUPS header lives inside the scrollable content, right after the
    // stems — groups aren't a fixed strip pinned to the bottom, they're part
    // of the same item list you scroll through and focus.
    groupsHeaderLabel.setText ("GROUPS", juce::dontSendNotification);
    groupsHeaderLabel.setFont (juce::Font (juce::FontOptions (10.5f, juce::Font::bold)));
    groupsHeaderLabel.setColour (juce::Label::textColourId, ShellColours::textDim);
    groupsHeaderLabel.setJustificationType (juce::Justification::centredLeft);
    stemsContent.addAndMakeVisible (groupsHeaderLabel);

    addStemButton.setWantsKeyboardFocus (false);
    addStemButton.setEnabled (false);
    addStemButton.onClick = [this]
    {
        // useOSNativeDialogBox = false: macOS's native NSOpenPanel has a
        // long-standing quirk where setAllowedFileTypes: greys out files it
        // should allow (a filter with several extensions can end up
        // rejecting all of them). JUCE's own cross-platform browser doesn't
        // have that problem.
        auto chooser = std::make_shared<juce::FileChooser> (
            "Add stem(s)", juce::File(), "*.wav;*.aiff;*.aif;*.flac;*.mp3;*.m4a;*.mp4;*.aac",
            false);

        chooser->launchAsync (juce::FileBrowserComponent::openMode
                                   | juce::FileBrowserComponent::canSelectMultipleItems,
            [this, chooser] (const juce::FileChooser& fc)
            {
                auto files = fc.getResults();
                if (! files.isEmpty())
                    addStemFiles (files);
            });
    };
    leftPanel.addAndMakeVisible (addStemButton);

    leftPanel.addAndMakeVisible (seekBar);

    prevButton.onClick = [this] { audioProcessor.getPlaylist().selectPrevious(); };
    playButton.onClick = [this] { audioProcessor.togglePreviewPlayback(); updateTransportButtonText(); };
    nextButton.onClick = [this] { audioProcessor.getPlaylist().selectNext(); };
    for (auto* b : { &prevButton, &playButton, &nextButton })
    {
        b->setWantsKeyboardFocus (false);
        leftPanel.addAndMakeVisible (*b);
    }
    playButton.setEnabled (false);

    // ---- center panel ----
    addAndMakeVisible (centerPanel);

    focusedItemLabel.setJustificationType (juce::Justification::centred);
    focusedItemLabel.setFont (juce::Font (juce::FontOptions (16.0f, juce::Font::bold)));
    focusedItemLabel.setColour (juce::Label::textColourId, ShellColours::text);
    centerPanel.addAndMakeVisible (focusedItemLabel);

    infoLabel.setJustificationType (juce::Justification::centred);
    infoLabel.setFont (juce::Font (juce::FontOptions (12.0f)));
    infoLabel.setColour (juce::Label::textColourId, ShellColours::textDim);
    centerPanel.addAndMakeVisible (infoLabel);

    setupShellKnob (centerPanel, driveKnob, "DRIVE", "x");
    setupShellKnob (centerPanel, airKnob, "AIR", " dB");
    setupShellKnob (centerPanel, ceilingKnob, "CEILING", " dB");

    driveAttachment = std::make_unique<juce::AudioProcessorValueTreeState::SliderAttachment> (
        audioProcessor.apvts, ParamIDs::drive, driveKnob.slider);
    airAttachment = std::make_unique<juce::AudioProcessorValueTreeState::SliderAttachment> (
        audioProcessor.apvts, ParamIDs::air, airKnob.slider);
    ceilingAttachment = std::make_unique<juce::AudioProcessorValueTreeState::SliderAttachment> (
        audioProcessor.apvts, ParamIDs::peakCeiling, ceilingKnob.slider);

    fxPlaceholderLabel.setText ("FX (EQ / Dynamics / Reverb) — coming soon", juce::dontSendNotification);
    fxPlaceholderLabel.setJustificationType (juce::Justification::centred);
    fxPlaceholderLabel.setColour (juce::Label::textColourId, ShellColours::textDim);
    centerPanel.addAndMakeVisible (fxPlaceholderLabel);

    // ---- right panel ----
    addAndMakeVisible (rightPanel);

    playlistViewport.setViewedComponent (&playlistContent, false);
    playlistViewport.setScrollBarsShown (true, false);
    rightPanel.addAndMakeVisible (playlistViewport);

    masterFileButton.onClick = [this] { startMasterCurrent(); };
    masterAllButton.onClick = [this] { startMasterAll(); };
    revealButton.onClick = [this] { if (lastRevealFile.existsAsFile()) lastRevealFile.revealToUser(); };
    for (auto* b : { &masterFileButton, &masterAllButton, &revealButton })
    {
        b->setWantsKeyboardFocus (false);
        rightPanel.addAndMakeVisible (*b);
    }
    masterFileButton.setEnabled (false);
    masterAllButton.setEnabled (false);
    revealButton.setVisible (false);

    rightPanel.addAndMakeVisible (progressBar);
    progressBar.setVisible (false);

    statusLabel.setJustificationType (juce::Justification::centred);
    statusLabel.setColour (juce::Label::textColourId, ShellColours::textDim);
    statusLabel.setFont (juce::Font (juce::FontOptions (12.5f)));
    rightPanel.addAndMakeVisible (statusLabel);
    setStatus ("Ready.");

    audioProcessor.setOnPlaylistUiChanged ([this] { refreshAll(); });
    audioProcessor.setOnMixAnalysisReady ([this] (const juce::File& mixFile)
    {
        currentMixPreviewFile = mixFile;
        refreshAll();
    });

    setSize (1280, 720);
    startTimerHz (30);

    refreshAll();
}

StandaloneShellEditor::~StandaloneShellEditor()
{
    audioProcessor.setOnPlaylistUiChanged (nullptr);
    audioProcessor.setOnMixAnalysisReady (nullptr);

    if (&juce::LookAndFeel::getDefaultLookAndFeel() == &darkLookAndFeel)
        juce::LookAndFeel::setDefaultLookAndFeel (nullptr);

    setLookAndFeel (nullptr);
}

void StandaloneShellEditor::paint (juce::Graphics& g)
{
    g.fillAll (ShellColours::background);

    auto drawPanel = [&] (juce::Component& c)
    {
        auto b = c.getBounds().toFloat();
        g.setColour (ShellColours::panel);
        g.fillRoundedRectangle (b, 6.0f);
        g.setColour (ShellColours::track);
        g.drawRoundedRectangle (b, 6.0f, 1.0f);
    };

    drawPanel (leftPanel);
    drawPanel (centerPanel);
    drawPanel (rightPanel);

    if (isDragOver)
    {
        g.setColour (ShellColours::accent.withAlpha (0.9f));
        g.drawRoundedRectangle (getLocalBounds().reduced (4).toFloat(), 8.0f, 2.0f);
    }
}

void StandaloneShellEditor::resized()
{
    auto area = getLocalBounds().reduced (12);

    auto topBar = area.removeFromTop (32);
    settingsButton.setBounds (topBar.removeFromRight (40));
    titleLabel.setBounds (topBar);

    area.removeFromTop (8);

    auto left = area.removeFromLeft (300);
    area.removeFromLeft (12);
    auto right = area.removeFromRight (300);
    area.removeFromRight (12);
    auto center = area;

    leftPanel.setBounds (left);
    centerPanel.setBounds (center);
    rightPanel.setBounds (right);

    // ---- left panel ----
    {
        auto b = leftPanel.getLocalBounds().reduced (8);
        songTitleLabel.setBounds (b.removeFromTop (32));
        b.removeFromTop (8);

        auto transportRow = b.removeFromBottom (36);
        b.removeFromBottom (6);
        seekBar.setBounds (b.removeFromBottom (70));
        b.removeFromBottom (8);
        addStemButton.setBounds (b.removeFromBottom (28));
        b.removeFromBottom (8);

        stemsViewport.setBounds (b);

        prevButton.setBounds (transportRow.removeFromLeft (50));
        transportRow.removeFromLeft (4);
        nextButton.setBounds (transportRow.removeFromRight (50));
        transportRow.removeFromRight (4);
        playButton.setBounds (transportRow);

        layoutLeftPanelList();
    }

    // ---- center panel ----
    {
        auto b = centerPanel.getLocalBounds().reduced (10);
        focusedItemLabel.setBounds (b.removeFromTop (26));
        infoLabel.setBounds (b.removeFromTop (18));
        b.removeFromTop (10);

        auto knobArea = b.removeFromTop (190);
        auto kw = knobArea.getWidth() / 3;
        auto layoutKnob = [] (juce::Rectangle<int> rb, LabelledKnob& knob)
        {
            knob.title.setBounds (rb.removeFromTop (22));
            knob.slider.setBounds (rb);
        };
        layoutKnob (knobArea.removeFromLeft (kw).reduced (16), driveKnob);
        layoutKnob (knobArea.removeFromLeft (kw).reduced (16), airKnob);
        layoutKnob (knobArea.reduced (16), ceilingKnob);

        b.removeFromTop (14);
        fxPlaceholderLabel.setBounds (b);
    }

    // ---- right panel ----
    {
        auto b = rightPanel.getLocalBounds().reduced (8);
        auto bottomBlock = b.removeFromBottom (140);
        playlistViewport.setBounds (b);

        auto masterRow = bottomBlock.removeFromTop (36);
        masterFileButton.setBounds (masterRow.removeFromLeft (masterRow.getWidth() / 2).reduced (4));
        masterAllButton.setBounds (masterRow.reduced (4));

        bottomBlock.removeFromTop (6);
        progressBar.setBounds (bottomBlock.removeFromTop (14));
        bottomBlock.removeFromTop (6);
        statusLabel.setBounds (bottomBlock.removeFromTop (18));
        revealButton.setBounds (bottomBlock.removeFromTop (26));

        auto contentWidth = juce::jmax (playlistViewport.getWidth() - playlistViewport.getScrollBarThickness(), 100);
        playlistContent.setSize (contentWidth, juce::jmax (playlistContent.getHeight(), playlistViewport.getHeight()));

        const int rowHeight = 32;
        for (int i = 0; i < songRows.size(); ++i)
            songRows[i]->setBounds (0, i * rowHeight, playlistContent.getWidth(), rowHeight);
    }
}

bool StandaloneShellEditor::keyPressed (const juce::KeyPress& key)
{
    if (key == juce::KeyPress::spaceKey)
    {
        audioProcessor.togglePreviewPlayback();
        updateTransportButtonText();
        return true;
    }

    // Cmd+G groups the cmd-click multi-selection into a new group.
    if (key.getModifiers().isCommandDown()
        && (key.getKeyCode() == 'G' || key.getKeyCode() == 'g')
        && ! selectedStems.empty())
    {
        createGroupFromSelection();
        return true;
    }

    return false;
}

bool StandaloneShellEditor::isInterestedInFileDrag (const juce::StringArray& files)
{
    for (auto& f : files)
        if (f.endsWithIgnoreCase (".wav") || f.endsWithIgnoreCase (".aiff") || f.endsWithIgnoreCase (".aif")
            || f.endsWithIgnoreCase (".flac") || f.endsWithIgnoreCase (".mp3") || f.endsWithIgnoreCase (".m4a")
            || f.endsWithIgnoreCase (".mp4") || f.endsWithIgnoreCase (".aac"))
            return true;
    return false;
}

void StandaloneShellEditor::fileDragEnter (const juce::StringArray&, int, int)
{
    isDragOver = true;
    repaint();
}

void StandaloneShellEditor::fileDragExit (const juce::StringArray&)
{
    isDragOver = false;
    repaint();
}

void StandaloneShellEditor::filesDropped (const juce::StringArray& files, int x, int y)
{
    isDragOver = false;
    repaint();

    if (files.isEmpty())
        return;

    juce::Array<juce::File> droppedFiles;
    for (auto& f : files)
        droppedFiles.add (juce::File (f));

    // Everything you drag is a stem — there are no "main file" songs here. A
    // drop onto the left panel adds stems to the current song; a drop onto the
    // queue (right side, or when nothing is loaded yet) starts a new song made
    // of those stems.
    bool droppedOnLeftPanel = leftPanel.getBounds().contains (x, y);

    if (droppedOnLeftPanel && audioProcessor.getPlaylist().getCurrentEntry() != nullptr)
        addStemFiles (droppedFiles);
    else
        createSongFromStems (droppedFiles);
}

void StandaloneShellEditor::createSongFromStems (const juce::Array<juce::File>& files)
{
    if (files.isEmpty())
        return;

    // Auto-name from the stems' shared parent folder (stem sets usually live in
    // a folder named after the song), falling back to the first file's name.
    auto parent = files[0].getParentDirectory();
    juce::String name = parent.getFileName();
    if (name.isEmpty())
        name = files[0].getFileNameWithoutExtension();

    auto& pl = audioProcessor.getPlaylist();
    bool hadCurrent = pl.getCurrentIndex() >= 0;

    int idx = pl.addNamedSong (name, parent);

    // Only steal focus/playback for the new song if nothing was loaded — a drop
    // while another song is current just queues it up.
    if (! hadCurrent)
        pl.setCurrentIndex (idx);

    pl.addStemsToEntry (idx, files);
}

void StandaloneShellEditor::addStemFiles (const juce::Array<juce::File>& files)
{
    auto& pl = audioProcessor.getPlaylist();
    int idx = pl.getCurrentIndex();
    if (idx >= 0)
        pl.addStemsToEntry (idx, files);
}

// Lays out the single scrollable list in the left panel: the stems, then a
// GROUPS header, then the group rows — all inside stemsContent.
void StandaloneShellEditor::layoutLeftPanelList()
{
    auto contentWidth = juce::jmax (stemsViewport.getWidth() - stemsViewport.getScrollBarThickness(), 100);

    // Tall track lanes (room for a name, mix controls, and an FX chain) — and
    // a folder-style hierarchy: ungrouped stems first, then each group header
    // with its member stems nested (indented) beneath it.
    const int rowHeight = kTrackRowHeight;
    const int indent = 16;

    groupsHeaderLabel.setVisible (false); // groups are inline headers now, no separate section

    auto* entry = audioProcessor.getPlaylist().getCurrentEntry();
    int y = 0;

    auto placeStem = [&] (int i, int x)
    {
        if (i >= 0 && i < stemRows.size())
        {
            stemRows[i]->setBounds (x, y, contentWidth - x, rowHeight);
            y += rowHeight;
        }
    };

    if (entry != nullptr)
    {
        for (int i = 0; i < (int) entry->stems.size(); ++i)
            if (entry->stems[(size_t) i].groupIndex < 0)
                placeStem (i, 0);

        for (int g = 0; g < (int) entry->groups.size() && g < groupRows.size(); ++g)
        {
            groupRows[g]->setBounds (0, y, contentWidth, rowHeight);
            y += rowHeight;

            for (int i = 0; i < (int) entry->stems.size(); ++i)
                if (entry->stems[(size_t) i].groupIndex == g)
                    placeStem (i, indent);
        }
    }
    else
    {
        for (int i = 0; i < stemRows.size(); ++i)
            placeStem (i, 0);
    }

    stemsContent.setSize (contentWidth, juce::jmax (y, stemsViewport.getHeight()));
}

void StandaloneShellEditor::createGroupFromSelection (int fallbackStem)
{
    auto& pl = audioProcessor.getPlaylist();
    int idx = pl.getCurrentIndex();
    if (idx < 0)
        return;

    std::vector<int> stems (selectedStems.begin(), selectedStems.end());
    if (stems.empty() && fallbackStem >= 0)
        stems.push_back (fallbackStem);
    if (stems.empty())
        return;

    int newGroup = pl.createGroup (idx, stems);
    selectedStems.clear();
    if (newGroup >= 0)
        audioProcessor.setFocusedGroup (newGroup);

    refreshAll();
}

void StandaloneShellEditor::showStemContextMenu (int stemRow)
{
    auto& pl = audioProcessor.getPlaylist();
    auto* e = pl.getCurrentEntry();
    if (e == nullptr || stemRow < 0 || stemRow >= (int) e->stems.size())
        return;

    // Right-clicking a stem that isn't part of the current selection makes it
    // the selection, so "Group selected" does the obvious thing.
    if (selectedStems.find (stemRow) == selectedStems.end())
    {
        selectedStems.clear();
        selectedStems.insert (stemRow);
        refreshAll();
    }

    int count = (int) selectedStems.size();
    int currentGroup = e->stems[(size_t) stemRow].groupIndex;

    juce::PopupMenu menu;
    menu.addItem (1, count > 1 ? juce::String::formatted ("Group %d selected stems", count)
                               : "Group into new group");
    if (currentGroup >= 0)
        menu.addItem (2, "Remove from group");
    menu.addSeparator();
    menu.addItem (3, "Remove stem");

    menu.showMenuAsync (juce::PopupMenu::Options(),
        [this, stemRow] (int result)
        {
            auto& pl2 = audioProcessor.getPlaylist();
            int idx = pl2.getCurrentIndex();
            if (result == 1)
                createGroupFromSelection (stemRow);
            else if (result == 2)
                pl2.setStemGroup (idx, stemRow, -1);
            else if (result == 3)
                pl2.removeStem (idx, stemRow);
        });
}

void StandaloneShellEditor::showSettingsMenu()
{
    juce::PopupMenu menu;
    menu.addItem (1, "Loop current track", true, audioProcessor.isLoopEnabled());
    menu.addItem (2, "Auto-advance to next in queue", true, audioProcessor.isAutoAdvanceEnabled());
    menu.addSeparator();
    menu.addItem (3, "Loudness targets...");

    menu.showMenuAsync (juce::PopupMenu::Options().withTargetComponent (&settingsButton),
        [this] (int result)
        {
            if (result == 1)
                audioProcessor.setLoopEnabled (! audioProcessor.isLoopEnabled());
            else if (result == 2)
                audioProcessor.setAutoAdvanceEnabled (! audioProcessor.isAutoAdvanceEnabled());
            else if (result == 3)
                showLoudnessSettingsDialog();
        });
}

void StandaloneShellEditor::showLoudnessSettingsDialog()
{
    auto* alert = new juce::AlertWindow ("Loudness Targets",
        "Integrated loudness (LUFS) targets for export and preview playback. "
        "Each song's Ceiling knob still applies as a true-peak safety limit on export.",
        juce::AlertWindow::NoIcon);
    alert->addTextEditor ("exportLufs", juce::String (audioProcessor.getExportTargetLufs(), 1), "Export target (LUFS):");
    alert->addTextEditor ("previewLufs", juce::String (audioProcessor.getPreviewTargetLufs(), 1), "Preview target (LUFS):");
    alert->addButton ("Save", 1);
    alert->addButton ("Cancel", 0);

    alert->enterModalState (true, juce::ModalCallbackFunction::create (
        [this, alert] (int result)
        {
            if (result == 1)
            {
                auto exportLufs = alert->getTextEditorContents ("exportLufs").getDoubleValue();
                auto previewLufs = alert->getTextEditorContents ("previewLufs").getDoubleValue();
                audioProcessor.setExportTargetLufs (juce::jlimit (-30.0, -3.0, exportLufs));
                audioProcessor.setPreviewTargetLufs (juce::jlimit (-30.0, -3.0, previewLufs));
            }
        }), true);
}

void StandaloneShellEditor::startMasterCurrent()
{
    masterFileButton.setEnabled (false);
    masterAllButton.setEnabled (false);
    revealButton.setVisible (false);
    progressBar.setVisible (true);
    setStatus ("Mastering...");

    audioProcessor.getPlaylist().masterCurrent (audioProcessor.getExportTargetLufs(),
        [this] (bool success, juce::String error, double achievedLufs, float achievedPeakDb)
        {
            progressBar.setVisible (false);

            if (success)
            {
                if (auto* e = audioProcessor.getPlaylist().getCurrentEntry())
                {
                    lastRevealFile = e->masteredOutputFile;
                    revealButton.setVisible (true);
                    setStatus (juce::String::formatted ("Saved: %s  (%.1f LUFS, %.1f dBFS peak)",
                                                        e->masteredOutputFile.getFileName().toRawUTF8(),
                                                        achievedLufs, achievedPeakDb));
                }
            }
            else
            {
                setStatus ("Error: " + error);
            }

            refreshAll();
        });
}

void StandaloneShellEditor::startMasterAll()
{
    masterFileButton.setEnabled (false);
    masterAllButton.setEnabled (false);
    revealButton.setVisible (false);
    progressBar.setVisible (true);
    setStatus ("Mastering all tracks...");

    audioProcessor.getPlaylist().masterAll (audioProcessor.getExportTargetLufs(),
        [this] (int done, int total)
        {
            setStatus (juce::String::formatted ("Mastering all tracks... (%d / %d)", done, total));
            refreshAll();
        },
        [this]
        {
            progressBar.setVisible (false);
            setStatus ("Master All complete.");

            auto& pl = audioProcessor.getPlaylist();
            for (int i = pl.getNumEntries() - 1; i >= 0; --i)
            {
                auto* e = pl.getEntry (i);
                if (e != nullptr && e->status == PlaylistManager::Entry::Status::Mastered)
                {
                    lastRevealFile = e->masteredOutputFile;
                    revealButton.setVisible (true);
                    break;
                }
            }

            refreshAll();
        });
}

void StandaloneShellEditor::setStatus (const juce::String& text)
{
    statusLabel.setText (text, juce::dontSendNotification);
}

void StandaloneShellEditor::updateTransportButtonText()
{
    playButton.setButtonText (audioProcessor.isPreviewPlaying() ? "Stop" : "Play");
}

void StandaloneShellEditor::refreshAll()
{
    auto& pl = audioProcessor.getPlaylist();
    auto* entry = pl.getCurrentEntry();
    bool hasSong = entry != nullptr;
    auto focusTarget = audioProcessor.getFocusTarget();
    int focusedStem = audioProcessor.getFocusedStemIndex();
    int focusedGroup = audioProcessor.getFocusedGroupIndex();

    if (! songTitleLabel.isBeingEdited())
        songTitleLabel.setText (hasSong ? entry->originalFile.getFileNameWithoutExtension() : "No song loaded",
                                juce::dontSendNotification);
    addStemButton.setEnabled (hasSong);

    // ---- stems list ----
    int numStems = hasSong ? (int) entry->stems.size() : 0;

    // Prune any multi-selection entries that no longer point at a real stem.
    for (auto it = selectedStems.begin(); it != selectedStems.end(); )
        it = (*it < numStems) ? std::next (it) : selectedStems.erase (it);

    juce::StringArray groupNames;
    if (hasSong)
        for (auto& group : entry->groups)
            groupNames.add (group.name);

    while (stemRows.size() < numStems)
    {
        auto* row = stemRows.add (new ShellStemRowComponent());
        row->onSelect = [this] (int idx) { selectedStems.clear(); selectedStems.insert (idx); audioProcessor.setFocusedStem (idx); refreshAll(); };
        row->onToggleSelect = [this] (int idx)
        {
            if (selectedStems.count (idx)) selectedStems.erase (idx);
            else                          selectedStems.insert (idx);
            audioProcessor.setFocusedStem (idx);
            refreshAll();
        };
        row->onContextMenu = [this] (int idx) { showStemContextMenu (idx); };
        row->onRemove = [this] (int idx) { audioProcessor.getPlaylist().removeStem (audioProcessor.getPlaylist().getCurrentIndex(), idx); };
        row->onToggleMute = [this] (int idx, bool m) { audioProcessor.getPlaylist().setStemMute (audioProcessor.getPlaylist().getCurrentIndex(), idx, m); };
        row->onToggleSolo = [this] (int idx, bool s) { audioProcessor.getPlaylist().setStemSolo (audioProcessor.getPlaylist().getCurrentIndex(), idx, s); };
        row->onAssignGroup = [this] (int idx, int groupIdx) { audioProcessor.getPlaylist().setStemGroup (audioProcessor.getPlaylist().getCurrentIndex(), idx, groupIdx); };
        row->onNewGroup = [this] (int idx) { createGroupFromSelection (idx); };
        stemsContent.addAndMakeVisible (row);
    }
    while (stemRows.size() > numStems)
        stemRows.removeLast();

    for (int i = 0; i < numStems; ++i)
    {
        auto& s = entry->stems[(size_t) i];
        juce::String status = s.status == StemEntry::Status::Importing ? "Importing..."
                             : s.status == StemEntry::Status::Failed    ? "Error"
                                                                         : juce::String();
        bool focused = focusTarget == MasteringSuiteAudioProcessor::FocusTarget::Stem && focusedStem == i;
        // A stem takes its group's colour when grouped (so a group and its
        // members read as one coloured set); ungrouped stems stay neutral.
        juce::Colour stemColour = s.groupIndex >= 0 ? ShellColours::trackColour (s.groupIndex)
                                                     : ShellColours::track;
        stemRows[i]->update (i, s.originalFile.getFileNameWithoutExtension(), status, focused,
                            selectedStems.count (i) > 0, s.mute, s.solo,
                            s.status != StemEntry::Status::Importing, s.groupIndex, groupNames, stemColour);
    }

    // ---- groups list ----
    int numGroups = hasSong ? (int) entry->groups.size() : 0;

    while (groupRows.size() < numGroups)
    {
        auto* row = groupRows.add (new GroupRowComponent());
        row->onSelect = [this] (int idx) { audioProcessor.setFocusedGroup (idx); refreshAll(); };
        row->onRemove = [this] (int idx) { audioProcessor.getPlaylist().removeGroup (audioProcessor.getPlaylist().getCurrentIndex(), idx); };
        row->onToggleMute = [this] (int idx, bool m) { audioProcessor.getPlaylist().setGroupMute (audioProcessor.getPlaylist().getCurrentIndex(), idx, m); };
        row->onToggleSolo = [this] (int idx, bool s) { audioProcessor.getPlaylist().setGroupSolo (audioProcessor.getPlaylist().getCurrentIndex(), idx, s); };
        row->onGainChanged = [this] (int idx, float g) { audioProcessor.getPlaylist().setGroupGainDb (audioProcessor.getPlaylist().getCurrentIndex(), idx, g); };
        row->onRename = [this] (int idx, juce::String name) { audioProcessor.getPlaylist().setGroupName (audioProcessor.getPlaylist().getCurrentIndex(), idx, name); };
        stemsContent.addAndMakeVisible (row);
    }
    while (groupRows.size() > numGroups)
        groupRows.removeLast();

    for (int i = 0; i < numGroups; ++i)
    {
        auto& group = entry->groups[(size_t) i];
        bool focused = focusTarget == MasteringSuiteAudioProcessor::FocusTarget::Group && focusedGroup == i;
        groupRows[i]->update (i, group.name, focused, group.gainDb, group.mute, group.solo,
                             ShellColours::trackColour (i));
    }

    // ---- focused item + knobs ----
    bool mainFocused = focusTarget == MasteringSuiteAudioProcessor::FocusTarget::Main;
    if (! hasSong)
        focusedItemLabel.setText ("NO SONG LOADED", juce::dontSendNotification);
    else if (mainFocused)
        focusedItemLabel.setText ("MAIN: " + entry->originalFile.getFileNameWithoutExtension(), juce::dontSendNotification);
    else if (focusTarget == MasteringSuiteAudioProcessor::FocusTarget::Stem && focusedStem < numStems)
        focusedItemLabel.setText ("STEM: " + entry->stems[(size_t) focusedStem].originalFile.getFileNameWithoutExtension(),
                                  juce::dontSendNotification);
    else if (focusTarget == MasteringSuiteAudioProcessor::FocusTarget::Group && focusedGroup < numGroups)
        focusedItemLabel.setText ("GROUP: " + entry->groups[(size_t) focusedGroup].name,
                                  juce::dontSendNotification);

    // ---- format info for whatever's focused ----
    auto formatInfoText = [] (double sr, double dur, int ch)
    {
        if (sr <= 0.0)
            return juce::String();
        juce::String chStr = "Mono";
        if (ch == 2) chStr = "Stereo";
        else if (ch > 2) chStr = juce::String (ch) + " ch";
        int totalSecs = (int) dur;
        return juce::String::formatted ("%.1f kHz \xC2\xB7 %s \xC2\xB7 %d:%02d",
                                        sr / 1000.0, chStr.toRawUTF8(), totalSecs / 60, totalSecs % 60);
    };

    juce::String infoText;
    if (hasSong)
    {
        if (mainFocused)
        {
            if (entry->stems.empty())
                infoText = formatInfoText (entry->sampleRate, entry->durationSeconds, entry->numChannels);
            else
                infoText = juce::String (numStems) + (numStems == 1 ? " stem" : " stems") + " summed";

            if (entry->status == PlaylistManager::Entry::Status::Mastered)
                infoText += juce::String::formatted ("  \xE2\x80\x94  last export: %.1f LUFS, %.1f dBFS peak",
                                                     entry->lastAchievedLufs, entry->lastAchievedPeakDb);
        }
        else if (focusTarget == MasteringSuiteAudioProcessor::FocusTarget::Stem && focusedStem < numStems)
        {
            auto& s = entry->stems[(size_t) focusedStem];
            infoText = formatInfoText (s.sampleRate, s.durationSeconds, s.numChannels);
        }
        else if (focusTarget == MasteringSuiteAudioProcessor::FocusTarget::Group && focusedGroup < numGroups)
        {
            int members = 0;
            for (auto& s : entry->stems)
                if (s.groupIndex == focusedGroup)
                    ++members;
            infoText = juce::String (members) + (members == 1 ? " stem" : " stems") + " in this group";
        }
    }
    infoLabel.setText (infoText, juce::dontSendNotification);

    songTitleLabel.setColour (juce::Label::textColourId,
                              mainFocused ? ShellColours::accent : ShellColours::text);

    // Waveform shows whichever item is focused. Main track and a focused group
    // both show the combined-stems mix (kept fresh by the background
    // MixAnalysisJob, which also runs for the 0-stem case so this always has
    // something to show); a focused stem shows its own individual file instead.
    juce::File waveformFile;
    if (hasSong)
    {
        if (focusTarget == MasteringSuiteAudioProcessor::FocusTarget::Stem
            && focusedStem < numStems
            && entry->stems[(size_t) focusedStem].status != StemEntry::Status::Importing)
        {
            waveformFile = entry->stems[(size_t) focusedStem].workingWavFile;
        }
        else
        {
            waveformFile = currentMixPreviewFile;
        }
    }
    seekBar.setFile (waveformFile);

    // ---- transport ----
    bool hasPreview = audioProcessor.hasPreviewLoaded();
    playButton.setEnabled (hasPreview);
    prevButton.setEnabled (pl.getCurrentIndex() > 0);
    nextButton.setEnabled (pl.getCurrentIndex() >= 0 && pl.getCurrentIndex() + 1 < pl.getNumEntries());

    // ---- playlist ----
    int numSongs = pl.getNumEntries();

    while (songRows.size() < numSongs)
    {
        auto* row = songRows.add (new ShellSongRowComponent());
        row->onSelect = [this] (int idx) { audioProcessor.getPlaylist().setCurrentIndex (idx); };
        row->onRemove = [this] (int idx) { audioProcessor.getPlaylist().removeEntry (idx); };
        playlistContent.addAndMakeVisible (row);
    }
    while (songRows.size() > numSongs)
        songRows.removeLast();

    for (int i = 0; i < numSongs; ++i)
    {
        auto* e = pl.getEntry (i);
        if (e == nullptr)
            continue;

        juce::String statusText;
        juce::Colour statusColour = ShellColours::textDim;

        using Status = PlaylistManager::Entry::Status;
        switch (e->status)
        {
            case Status::Importing: statusText = "Importing..."; break;
            case Status::Ready:     statusText = "Ready"; break;
            case Status::Failed:    statusText = "Error"; statusColour = ShellColours::errorColour; break;
            case Status::Mastering: statusText = "Mastering..."; statusColour = ShellColours::accent; break;
            case Status::Mastered:  statusText = "Mastered"; statusColour = ShellColours::successColour; break;
        }

        bool removable = e->status != Status::Importing && e->status != Status::Mastering;
        songRows[i]->update (i, e->originalFile.getFileNameWithoutExtension(), statusText, i == pl.getCurrentIndex(),
                            removable, statusColour);
    }

    bool hasReadyCurrent = entry != nullptr
        && (entry->status == PlaylistManager::Entry::Status::Ready
            || entry->status == PlaylistManager::Entry::Status::Mastering
            || entry->status == PlaylistManager::Entry::Status::Mastered);
    bool anyMastering = pl.isMasteringAny() || pl.isMasteringAll();
    masterFileButton.setEnabled (hasReadyCurrent && ! anyMastering);
    masterAllButton.setEnabled (numSongs > 0 && ! anyMastering);

    resized();
}

void StandaloneShellEditor::timerCallback()
{
    auto& pl = audioProcessor.getPlaylist();

    if (pl.isMasteringAny())
    {
        if (pl.isMasteringAll())
        {
            auto done = (double) pl.getMasterAllDone();
            auto total = (double) juce::jmax (1, pl.getMasterAllTotal());
            renderProgressValue = (done + (double) pl.getMasterProgress()) / total;
        }
        else
        {
            renderProgressValue = (double) pl.getMasterProgress();
        }
        progressBar.repaint();
    }
    else if (pl.isImporting())
    {
        renderProgressValue = (double) pl.getImportProgress();
        progressBar.repaint();
    }

    updateTransportButtonText();

    if (audioProcessor.checkPlaylistAutoAdvance())
        refreshAll();

    bool nowPlaying = audioProcessor.hasPreviewLoaded() && audioProcessor.isPreviewPlaying();

    if (nowPlaying)
    {
        seekBar.updatePlayhead();
        auto pos = audioProcessor.getPreviewPositionSeconds();
        auto len = audioProcessor.getPreviewLengthSeconds();
        setStatus (juce::String::formatted ("Playing %.1fs / %.1fs", pos, len));
    }
    else if (wasPlayingLastFrame)
    {
        auto* e = pl.getCurrentEntry();
        setStatus (e != nullptr ? "Loaded: " + e->originalFile.getFileNameWithoutExtension() : "Ready.");
    }

    wasPlayingLastFrame = nowPlaying;
}
