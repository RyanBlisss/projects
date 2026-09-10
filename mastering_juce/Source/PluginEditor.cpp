#include "PluginEditor.h"

namespace Colours2 {
static const juce::Colour background{0xff15161a};
static const juce::Colour panel{0xff1e1f25};
static const juce::Colour knobBody{0xff2a2b33};
static const juce::Colour track{0xff35363f};
static const juce::Colour accent{0xffff7a3d};
static const juce::Colour accentDim{0xff8a4326};
static const juce::Colour text{0xffe8e8ec};
static const juce::Colour textDim{0xff9a9aa5};
static const juce::Colour errorColour{0xffe05252};
static const juce::Colour successColour{0xff6fcf7a};
} // namespace Colours2

//==============================================================================
DarkKnobLookAndFeel::DarkKnobLookAndFeel() {
  setColour(juce::ResizableWindow::backgroundColourId, Colours2::background);
  setColour(juce::Slider::textBoxTextColourId, Colours2::text);
  setColour(juce::Slider::textBoxOutlineColourId,
            juce::Colours::transparentBlack);
  setColour(juce::Slider::textBoxBackgroundColourId,
            juce::Colours::transparentBlack);
  setColour(juce::Label::textColourId, Colours2::text);
  setColour(juce::TextButton::buttonColourId, Colours2::panel);
  setColour(juce::TextButton::buttonOnColourId, Colours2::accent);
  setColour(juce::TextButton::textColourOffId, Colours2::text);
  setColour(juce::TextButton::textColourOnId, Colours2::text);
  setColour(juce::ProgressBar::foregroundColourId, Colours2::accent);
  setColour(juce::ProgressBar::backgroundColourId, Colours2::track);
}

void DarkKnobLookAndFeel::drawRotarySlider(juce::Graphics &g, int x, int y,
                                           int width, int height,
                                           float sliderPosProportional,
                                           float rotaryStartAngle,
                                           float rotaryEndAngle,
                                           juce::Slider &) {
  auto bounds =
      juce::Rectangle<float>((float)x, (float)y, (float)width, (float)height)
          .reduced(6.0f);
  auto radius = juce::jmin(bounds.getWidth(), bounds.getHeight()) / 2.0f;
  auto centre = bounds.getCentre();
  auto angle = rotaryStartAngle +
               sliderPosProportional * (rotaryEndAngle - rotaryStartAngle);

  const float trackWidth = radius * 0.18f;
  auto arcRadius = radius - trackWidth;

  juce::Path backgroundArc;
  backgroundArc.addCentredArc(centre.x, centre.y, arcRadius, arcRadius, 0.0f,
                              rotaryStartAngle, rotaryEndAngle, true);
  g.setColour(Colours2::track);
  g.strokePath(backgroundArc,
               juce::PathStrokeType(trackWidth, juce::PathStrokeType::curved,
                                    juce::PathStrokeType::rounded));

  juce::Path valueArc;
  valueArc.addCentredArc(centre.x, centre.y, arcRadius, arcRadius, 0.0f,
                         rotaryStartAngle, angle, true);
  g.setColour(Colours2::accent);
  g.strokePath(valueArc,
               juce::PathStrokeType(trackWidth, juce::PathStrokeType::curved,
                                    juce::PathStrokeType::rounded));

  auto knobRadius = arcRadius - trackWidth * 0.9f;
  juce::ColourGradient grad(
      Colours2::knobBody.brighter(0.08f), centre.x, centre.y - knobRadius,
      Colours2::knobBody.darker(0.3f), centre.x, centre.y + knobRadius, false);
  g.setGradientFill(grad);
  g.fillEllipse(centre.x - knobRadius, centre.y - knobRadius, knobRadius * 2.0f,
                knobRadius * 2.0f);
  g.setColour(Colours2::track);
  g.drawEllipse(centre.x - knobRadius, centre.y - knobRadius, knobRadius * 2.0f,
                knobRadius * 2.0f, 1.2f);

  juce::Path pointer;
  auto pointerLength = knobRadius * 0.75f;
  auto pointerThickness = 2.6f;
  pointer.addRoundedRectangle(-pointerThickness * 0.5f, -knobRadius,
                              pointerThickness, pointerLength, 1.3f);
  pointer.applyTransform(
      juce::AffineTransform::rotation(angle).translated(centre));
  g.setColour(Colours2::accent);
  g.fillPath(pointer);
}

void DarkKnobLookAndFeel::drawButtonBackground(juce::Graphics &g,
                                               juce::Button &button,
                                               const juce::Colour &backgroundColour,
                                               bool isHighlighted,
                                               bool isDown) {
  auto bounds = button.getLocalBounds().toFloat().reduced(0.5f);
  auto corner = 6.0f;

  // backgroundColour is already resolved by the caller to buttonOnColourId
  // when the button is toggled on, buttonColourId otherwise — respecting it
  // (instead of a fixed colour) is what makes toggle buttons like Mute/Solo
  // visibly distinguish their on/off state.
  juce::Colour fill = backgroundColour;
  if (isDown)
    fill = fill.darker(0.25f);
  else if (isHighlighted)
    fill = fill.brighter(0.15f);

  g.setColour(fill);
  g.fillRoundedRectangle(bounds, corner);
  g.setColour(Colours2::track);
  g.drawRoundedRectangle(bounds, corner, 1.0f);
}

void DarkKnobLookAndFeel::drawDocumentWindowTitleBar(
    juce::DocumentWindow &window, juce::Graphics &g, int w, int h,
    int titleSpaceX, int titleSpaceW, const juce::Image *, bool) {
  if (cachedTitleBarImage.isNull() || cachedTitleText != window.getName() ||
      cachedTitleBarWidth != w || cachedTitleBarHeight != h) {
    cachedTitleBarImage = juce::Image(juce::Image::ARGB, juce::jmax(1, w),
                                      juce::jmax(1, h), true);
    juce::Graphics tg(cachedTitleBarImage);
    tg.fillAll(Colours2::panel);
    tg.setColour(Colours2::text);
    tg.setFont(juce::Font(juce::FontOptions(14.0f, juce::Font::bold)));
    tg.drawText(window.getName(), titleSpaceX, 0, titleSpaceW, h,
               juce::Justification::centred, true);

    cachedTitleText = window.getName();
    cachedTitleBarWidth = w;
    cachedTitleBarHeight = h;
  }

  g.drawImageAt(cachedTitleBarImage, 0, 0);
}

//==============================================================================
WaveformSeekBar::WaveformSeekBar(MasteringSuiteAudioProcessor &proc,
                                 juce::AudioFormatManager &fm)
    : processor(proc), thumbnail(512, fm, thumbnailCache) {
  thumbnail.addChangeListener(this);
}

WaveformSeekBar::~WaveformSeekBar() { thumbnail.removeChangeListener(this); }

void WaveformSeekBar::setFile(const juce::File &file) {
  if (file == currentFile)
    return;

  currentFile = file;

  if (file.existsAsFile())
    thumbnail.setSource(new juce::FileInputSource(file));
  else
    thumbnail.clear();

  repaint();
}

void WaveformSeekBar::clear() {
  currentFile = juce::File();
  thumbnail.clear();
  repaint();
}

void WaveformSeekBar::updatePlayhead() { repaint(); }

void WaveformSeekBar::paint(juce::Graphics &g) {
  auto bounds = getLocalBounds().toFloat();
  g.setColour(Colours2::panel);
  g.fillRoundedRectangle(bounds, 6.0f);

  if (thumbnail.getTotalLength() > 0.0) {
    g.setColour(Colours2::accent.withAlpha(0.85f));
    thumbnail.drawChannels(g, getLocalBounds().reduced(2), 0.0,
                           thumbnail.getTotalLength(), 1.0f);

    auto len = processor.getPreviewLengthSeconds();
    auto pos = processor.getPreviewPositionSeconds();
    if (len > 0.0) {
      auto px = (float)(pos / len) * (float)getWidth();
      g.setColour(juce::Colours::white);
      g.drawLine(px, 0.0f, px, (float)getHeight(), 2.0f);
    }
  } else {
    g.setColour(Colours2::textDim);
    g.setFont(juce::Font(juce::FontOptions(13.0f)));
    g.drawFittedText("No track loaded", getLocalBounds(),
                     juce::Justification::centred, 1);
  }

  g.setColour(Colours2::track);
  g.drawRoundedRectangle(bounds, 6.0f, 1.0f);
}

void WaveformSeekBar::mouseDown(const juce::MouseEvent &e) {
  seekToMouseX(e.x);
}

void WaveformSeekBar::mouseDrag(const juce::MouseEvent &e) {
  seekToMouseX(e.x);
}

void WaveformSeekBar::seekToMouseX(int x) {
  if (thumbnail.getTotalLength() <= 0.0 || getWidth() <= 0)
    return;

  auto proportion = juce::jlimit(0.0, 1.0, (double)x / (double)getWidth());
  processor.setPreviewPositionSeconds(proportion *
                                      processor.getPreviewLengthSeconds());
  repaint();
}

void WaveformSeekBar::changeListenerCallback(juce::ChangeBroadcaster *) {
  repaint();
}

//==============================================================================
PlaylistRowComponent::PlaylistRowComponent() {
  // Labels intercept clicks by default (for double-click-to-edit), which
  // silently ate clicks meant to select this row — let them pass through.
  nameLabel.setInterceptsMouseClicks(false, false);
  nameLabel.setFont(juce::Font(juce::FontOptions(13.0f)));
  nameLabel.setColour(juce::Label::textColourId, Colours2::text);
  addAndMakeVisible(nameLabel);

  statusLabel.setInterceptsMouseClicks(false, false);
  statusLabel.setFont(juce::Font(juce::FontOptions(11.0f)));
  statusLabel.setJustificationType(juce::Justification::centredRight);
  addAndMakeVisible(statusLabel);

  removeButton.onClick = [this] {
    if (onRemove)
      onRemove(row);
  };
  addAndMakeVisible(removeButton);
}

void PlaylistRowComponent::update(int rowIndex, const juce::String &name,
                                  const juce::String &status, bool selected,
                                  bool removable, juce::Colour statusColour) {
  row = rowIndex;
  nameLabel.setText(name, juce::dontSendNotification);
  statusLabel.setText(status, juce::dontSendNotification);
  statusLabel.setColour(juce::Label::textColourId, statusColour);
  removeButton.setEnabled(removable);
  isSelected = selected;
  repaint();
}

void PlaylistRowComponent::paint(juce::Graphics &g) {
  if (isSelected) {
    g.setColour(Colours2::accent.withAlpha(0.18f));
    g.fillRoundedRectangle(getLocalBounds().toFloat().reduced(1.0f), 4.0f);
  }

  g.setColour(Colours2::track);
  g.drawLine(0.0f, (float)getHeight() - 1.0f, (float)getWidth(),
             (float)getHeight() - 1.0f);
}

void PlaylistRowComponent::resized() {
  auto b = getLocalBounds().reduced(4);
  removeButton.setBounds(b.removeFromRight(24));
  statusLabel.setBounds(b.removeFromRight(90));
  nameLabel.setBounds(b);
}

void PlaylistRowComponent::mouseUp(const juce::MouseEvent &e) {
  if (!removeButton.getBounds().contains(e.getPosition()) && onSelect)
    onSelect(row);
}

//==============================================================================
PlaylistPanel::PlaylistPanel(MasteringSuiteAudioProcessorEditor &editor)
    : editorRef(editor) {
  addAndMakeVisible(viewport);
  viewport.setViewedComponent(&content, false);
  viewport.setScrollBarsShown(true, false);
}

void PlaylistPanel::refresh() {
  auto &playlist = editorRef.getAudioProcessor().getPlaylist();
  int numEntries = playlist.getNumEntries();

  while (rows.size() < numEntries) {
    auto *row = rows.add(new PlaylistRowComponent());
    row->onSelect = [this](int idx) { editorRef.selectQueueEntry(idx); };
    row->onRemove = [this](int idx) { editorRef.removeQueueEntry(idx); };
    content.addAndMakeVisible(row);
  }
  while (rows.size() > numEntries)
    rows.removeLast();

  const int rowHeight = 32;
  auto contentWidth = juce::jmax(getWidth(), 100);

  for (int i = 0; i < numEntries; ++i) {
    auto *entry = playlist.getEntry(i);
    if (entry == nullptr)
      continue;

    juce::String statusText;
    juce::Colour statusColour = Colours2::textDim;

    using Status = PlaylistManager::Entry::Status;
    switch (entry->status) {
    case Status::Importing:
      statusText = "Importing...";
      break;
    case Status::Ready:
      statusText = "Ready";
      break;
    case Status::Failed:
      statusText = "Error";
      statusColour = Colours2::errorColour;
      break;
    case Status::Mastering:
      statusText = "Mastering...";
      statusColour = Colours2::accent;
      break;
    case Status::Mastered:
      statusText = "Mastered";
      statusColour = Colours2::successColour;
      break;
    }

    bool removable = entry->status != Status::Importing &&
                     entry->status != Status::Mastering;
    rows[i]->update(i, entry->originalFile.getFileName(), statusText,
                    i == playlist.getCurrentIndex(), removable, statusColour);
    rows[i]->setBounds(0, i * rowHeight, contentWidth, rowHeight);
  }

  content.setSize(contentWidth,
                  juce::jmax(numEntries * rowHeight, getHeight()));
  resized();
}

void PlaylistPanel::resized() {
  viewport.setBounds(getLocalBounds());

  auto contentWidth = viewport.getWidth() - viewport.getScrollBarThickness();
  content.setSize(juce::jmax(contentWidth, 100), content.getHeight());

  const int rowHeight = 32;
  for (int i = 0; i < rows.size(); ++i)
    rows[i]->setBounds(0, i * rowHeight, content.getWidth(), rowHeight);
}

void PlaylistPanel::paint(juce::Graphics &g) {
  g.setColour(Colours2::panel);
  g.fillRoundedRectangle(getLocalBounds().toFloat(), 6.0f);
  g.setColour(Colours2::track);
  g.drawRoundedRectangle(getLocalBounds().toFloat(), 6.0f, 1.0f);
}

//==============================================================================
static void setupKnob(juce::Component &parent,
                      MasteringSuiteAudioProcessorEditor::LabelledKnob &knob,
                      const juce::String &name, const juce::String &suffix) {
  knob.slider.setSliderStyle(juce::Slider::RotaryHorizontalVerticalDrag);
  knob.slider.setTextBoxStyle(juce::Slider::TextBoxBelow, false, 80, 20);
  knob.slider.setTextValueSuffix(suffix);
  knob.slider.setRotaryParameters(juce::MathConstants<float>::pi * 1.2f,
                                  juce::MathConstants<float>::pi * 2.8f, true);
  parent.addAndMakeVisible(knob.slider);

  knob.title.setText(name, juce::dontSendNotification);
  knob.title.setJustificationType(juce::Justification::centred);
  knob.title.setFont(juce::Font(juce::FontOptions(15.0f, juce::Font::bold)));
  parent.addAndMakeVisible(knob.title);
}

MasteringSuiteAudioProcessorEditor::MasteringSuiteAudioProcessorEditor(
    MasteringSuiteAudioProcessor &p)
    : juce::AudioProcessorEditor(&p), audioProcessor(p),
      waveformSeekBar(p, p.getFormatManager()), playlistPanel(*this),
      progressBar(renderProgressValue) {
  setLookAndFeel(&darkLookAndFeel);
  // Also apply app-wide, so standalone-wrapper windows (e.g. the Audio/MIDI
  // Settings dialog opened via "Options") pick up the dark theme too.
  juce::LookAndFeel::setDefaultLookAndFeel(&darkLookAndFeel);

  isStandaloneApp =
      (p.wrapperType == juce::AudioProcessor::wrapperType_Standalone);

  titleLabel.setText("MASTERING SUITE", juce::dontSendNotification);
  titleLabel.setFont(juce::Font(juce::FontOptions(22.0f, juce::Font::bold)));
  titleLabel.setJustificationType(juce::Justification::centred);
  titleLabel.setColour(juce::Label::textColourId, Colours2::text);
  addAndMakeVisible(titleLabel);

  setupKnob(*this, driveKnob, "DRIVE", "x");
  setupKnob(*this, airKnob, "AIR", " dB");
  setupKnob(*this, ceilingKnob, "CEILING", " dB");

  driveAttachment =
      std::make_unique<juce::AudioProcessorValueTreeState::SliderAttachment>(
          audioProcessor.apvts, ParamIDs::drive, driveKnob.slider);
  airAttachment =
      std::make_unique<juce::AudioProcessorValueTreeState::SliderAttachment>(
          audioProcessor.apvts, ParamIDs::air, airKnob.slider);
  ceilingAttachment =
      std::make_unique<juce::AudioProcessorValueTreeState::SliderAttachment>(
          audioProcessor.apvts, ParamIDs::peakCeiling, ceilingKnob.slider);

  dropZoneLabel.setText("Drag .wav / .aiff / .flac / .mp3 / .m4a files here",
                        juce::dontSendNotification);
  dropZoneLabel.setJustificationType(juce::Justification::centred);
  dropZoneLabel.setColour(juce::Label::textColourId, Colours2::textDim);
  dropZoneLabel.setFont(juce::Font(juce::FontOptions(14.0f)));
  addAndMakeVisible(dropZoneLabel);

  addAndMakeVisible(waveformSeekBar);

  prevButton.onClick = [this] {
    audioProcessor.getPlaylist().selectPrevious();
  };
  addAndMakeVisible(prevButton);
  prevButton.setVisible(isStandaloneApp);

  playButton.onClick = [this] {
    audioProcessor.togglePreviewPlayback();
    updateTransportButtonText();
  };
  playButton.setEnabled(false);
  addAndMakeVisible(playButton);
  playButton.setVisible(isStandaloneApp);

  nextButton.onClick = [this] { audioProcessor.getPlaylist().selectNext(); };
  addAndMakeVisible(nextButton);
  nextButton.setVisible(isStandaloneApp);

  addAndMakeVisible(playlistPanel);

  masterFileButton.onClick = [this] { startMasterCurrent(); };
  masterFileButton.setEnabled(false);
  addAndMakeVisible(masterFileButton);

  masterAllButton.onClick = [this] { startMasterAll(); };
  masterAllButton.setEnabled(false);
  addAndMakeVisible(masterAllButton);

  revealButton.onClick = [this] {
    if (lastRevealFile.existsAsFile())
      lastRevealFile.revealToUser();
  };
  addAndMakeVisible(revealButton);
  revealButton.setVisible(false);

  addAndMakeVisible(progressBar);
  progressBar.setVisible(false);

  statusLabel.setJustificationType(juce::Justification::centred);
  statusLabel.setColour(juce::Label::textColourId, Colours2::textDim);
  statusLabel.setFont(juce::Font(juce::FontOptions(13.0f)));
  addAndMakeVisible(statusLabel);
  setStatus("Ready.");

  audioProcessor.getPlaylist().setOnChanged([this] { refreshPlaylistUI(); });

  setSize(560, 760);
  startTimerHz(30);

  refreshPlaylistUI();
}

MasteringSuiteAudioProcessorEditor::~MasteringSuiteAudioProcessorEditor() {
  audioProcessor.getPlaylist().setOnChanged(nullptr);

  if (&juce::LookAndFeel::getDefaultLookAndFeel() == &darkLookAndFeel)
    juce::LookAndFeel::setDefaultLookAndFeel(nullptr);

  setLookAndFeel(nullptr);
}

void MasteringSuiteAudioProcessorEditor::paint(juce::Graphics &g) {
  g.fillAll(Colours2::background);

  if (isDragOver) {
    g.setColour(Colours2::accent.withAlpha(0.9f));
    g.drawRoundedRectangle(getLocalBounds().reduced(4).toFloat(), 8.0f, 2.0f);
  }
}

void MasteringSuiteAudioProcessorEditor::resized() {
  auto area = getLocalBounds().reduced(16);

  titleLabel.setBounds(area.removeFromTop(32));
  area.removeFromTop(8);

  auto knobArea = area.removeFromTop(160);
  auto knobWidth = knobArea.getWidth() / 3;
  auto layoutKnob = [](juce::Rectangle<int> b, LabelledKnob &knob) {
    knob.title.setBounds(b.removeFromTop(20));
    knob.slider.setBounds(b);
  };
  layoutKnob(knobArea.removeFromLeft(knobWidth).reduced(10), driveKnob);
  layoutKnob(knobArea.removeFromLeft(knobWidth).reduced(10), airKnob);
  layoutKnob(knobArea.reduced(10), ceilingKnob);

  area.removeFromTop(8);
  dropZoneLabel.setBounds(area.removeFromTop(20));

  area.removeFromTop(6);
  waveformSeekBar.setBounds(area.removeFromTop(80));

  area.removeFromTop(8);
  auto transportRow = area.removeFromTop(32);
  if (isStandaloneApp) {
    prevButton.setBounds(transportRow.removeFromLeft(60));
    transportRow.removeFromLeft(4);
    nextButton.setBounds(transportRow.removeFromRight(60));
    transportRow.removeFromRight(4);
    playButton.setBounds(transportRow);
  }

  area.removeFromTop(10);
  playlistPanel.setBounds(area.removeFromTop(180));

  area.removeFromTop(10);
  auto buttonRow = area.removeFromTop(36);
  masterFileButton.setBounds(
      buttonRow.removeFromLeft(buttonRow.getWidth() / 2).reduced(4));
  masterAllButton.setBounds(buttonRow.reduced(4));

  area.removeFromTop(8);
  progressBar.setBounds(area.removeFromTop(16));
  area.removeFromTop(6);
  statusLabel.setBounds(area.removeFromTop(20));
  revealButton.setBounds(area.removeFromTop(28).reduced(60, 0));
}

bool MasteringSuiteAudioProcessorEditor::isInterestedInFileDrag(
    const juce::StringArray &files) {
  for (auto &f : files)
    if (f.endsWithIgnoreCase(".wav") || f.endsWithIgnoreCase(".aiff") ||
        f.endsWithIgnoreCase(".aif") || f.endsWithIgnoreCase(".flac") ||
        f.endsWithIgnoreCase(".mp3") || f.endsWithIgnoreCase(".m4a") ||
        f.endsWithIgnoreCase(".mp4") || f.endsWithIgnoreCase(".aac"))
      return true;

  return false;
}

void MasteringSuiteAudioProcessorEditor::fileDragEnter(
    const juce::StringArray &, int, int) {
  isDragOver = true;
  repaint();
}

void MasteringSuiteAudioProcessorEditor::fileDragExit(
    const juce::StringArray &) {
  isDragOver = false;
  repaint();
}

void MasteringSuiteAudioProcessorEditor::filesDropped(
    const juce::StringArray &files, int, int) {
  isDragOver = false;
  repaint();

  if (files.isEmpty())
    return;

  juce::Array<juce::File> droppedFiles;
  for (auto &f : files)
    droppedFiles.add(juce::File(f));

  auto &pl = audioProcessor.getPlaylist();

  if (pl.getNumEntries() == 0) {
    addFilesToPlaylist(droppedFiles, PlaylistManager::InsertMode::ReplaceAll);
    return;
  }

  auto *alert = new juce::AlertWindow(
      droppedFiles.size() > 1 ? "Add Files?" : "Add File?",
      "You already have track(s) loaded. What would you like to do with the "
      "new file(s)?",
      juce::AlertWindow::QuestionIcon);
  alert->addButton("Cancel", 0);
  alert->addButton("Play Next", 1);
  alert->addButton("Add to Queue", 2);
  alert->enterModalState(
      true,
      juce::ModalCallbackFunction::create([this, droppedFiles](int result) {
        if (result == 1)
          addFilesToPlaylist(droppedFiles,
                             PlaylistManager::InsertMode::InsertAfterCurrent);
        else if (result == 2)
          addFilesToPlaylist(droppedFiles,
                             PlaylistManager::InsertMode::AppendToEnd);
      }),
      true);
}

void MasteringSuiteAudioProcessorEditor::selectQueueEntry(int index) {
  audioProcessor.getPlaylist().setCurrentIndex(index);
}

void MasteringSuiteAudioProcessorEditor::removeQueueEntry(int index) {
  audioProcessor.getPlaylist().removeEntry(index);
}

void MasteringSuiteAudioProcessorEditor::addFilesToPlaylist(
    const juce::Array<juce::File> &files, PlaylistManager::InsertMode mode) {
  audioProcessor.getPlaylist().addFiles(files, mode);
}

void MasteringSuiteAudioProcessorEditor::refreshPlaylistUI() {
  auto &pl = audioProcessor.getPlaylist();
  playlistPanel.refresh();

  auto *current = pl.getCurrentEntry();
  using Status = PlaylistManager::Entry::Status;
  bool hasReadyCurrent =
      current != nullptr && (current->status == Status::Ready ||
                             current->status == Status::Mastering ||
                             current->status == Status::Mastered);

  waveformSeekBar.setFile(hasReadyCurrent ? current->workingWavFile
                                          : juce::File());

  bool anyMastering = pl.isMasteringAny() || pl.isMasteringAll();
  masterFileButton.setEnabled(hasReadyCurrent && !anyMastering);
  masterAllButton.setEnabled(pl.getNumEntries() > 0 && !anyMastering);
  playButton.setEnabled(hasReadyCurrent);
  prevButton.setEnabled(pl.getCurrentIndex() > 0);
  nextButton.setEnabled(pl.getCurrentIndex() >= 0 &&
                        pl.getCurrentIndex() + 1 < pl.getNumEntries());

  if (pl.getNumEntries() == 0)
    dropZoneLabel.setText("Drag .wav / .aiff / .flac / .mp3 / .m4a files here",
                          juce::dontSendNotification);
  else if (current != nullptr)
    dropZoneLabel.setText(current->originalFile.getFileName(),
                          juce::dontSendNotification);
}

void MasteringSuiteAudioProcessorEditor::startMasterCurrent() {
  masterFileButton.setEnabled(false);
  masterAllButton.setEnabled(false);
  revealButton.setVisible(false);
  progressBar.setVisible(true);
  setStatus("Mastering...");

  audioProcessor.getPlaylist().masterCurrent(
      audioProcessor.getExportTargetLufs(),
      [this](bool success, juce::String error, double achievedLufs,
            float achievedPeakDb) {
        progressBar.setVisible(false);

        if (success) {
          if (auto *e = audioProcessor.getPlaylist().getCurrentEntry()) {
            lastRevealFile = e->masteredOutputFile;
            revealButton.setVisible(true);
            setStatus(juce::String::formatted(
                "Saved: %s  (%.1f LUFS, %.1f dBFS peak)",
                e->masteredOutputFile.getFileName().toRawUTF8(), achievedLufs,
                achievedPeakDb));
          }
        } else {
          setStatus("Error: " + error);
        }

        refreshPlaylistUI();
      });
}

void MasteringSuiteAudioProcessorEditor::startMasterAll() {
  masterFileButton.setEnabled(false);
  masterAllButton.setEnabled(false);
  revealButton.setVisible(false);
  progressBar.setVisible(true);
  setStatus("Mastering all tracks...");

  audioProcessor.getPlaylist().masterAll(
      audioProcessor.getExportTargetLufs(),
      [this](int done, int total) {
        setStatus(juce::String::formatted("Mastering all tracks... (%d / %d)",
                                          done, total));
        refreshPlaylistUI();
      },
      [this] {
        progressBar.setVisible(false);
        setStatus("Master All complete.");

        auto &pl = audioProcessor.getPlaylist();
        for (int i = pl.getNumEntries() - 1; i >= 0; --i) {
          auto *e = pl.getEntry(i);
          if (e != nullptr &&
              e->status == PlaylistManager::Entry::Status::Mastered) {
            lastRevealFile = e->masteredOutputFile;
            revealButton.setVisible(true);
            break;
          }
        }

        refreshPlaylistUI();
      });
}

void MasteringSuiteAudioProcessorEditor::setStatus(const juce::String &text) {
  statusLabel.setText(text, juce::dontSendNotification);
}

void MasteringSuiteAudioProcessorEditor::updateTransportButtonText() {
  playButton.setButtonText(audioProcessor.isPreviewPlaying() ? "Stop" : "Play");
}

void MasteringSuiteAudioProcessorEditor::timerCallback() {
  auto &pl = audioProcessor.getPlaylist();

  if (pl.isMasteringAny()) {
    if (pl.isMasteringAll()) {
      auto done = (double)pl.getMasterAllDone();
      auto total = (double)juce::jmax(1, pl.getMasterAllTotal());
      renderProgressValue = (done + (double)pl.getMasterProgress()) / total;
    } else {
      renderProgressValue = (double)pl.getMasterProgress();
    }
    progressBar.repaint();
  } else if (pl.isImporting()) {
    renderProgressValue = (double)pl.getImportProgress();
    progressBar.repaint();
  }

  updateTransportButtonText();

  if (audioProcessor.checkPlaylistAutoAdvance())
    refreshPlaylistUI();

  bool nowPlaying = isStandaloneApp && audioProcessor.hasPreviewLoaded() &&
                    audioProcessor.isPreviewPlaying();

  if (nowPlaying) {
    waveformSeekBar.updatePlayhead();
    auto pos = audioProcessor.getPreviewPositionSeconds();
    auto len = audioProcessor.getPreviewLengthSeconds();
    setStatus(juce::String::formatted("Playing %.1fs / %.1fs", pos, len));
  } else if (wasPlayingLastFrame) {
    auto *e = pl.getCurrentEntry();
    setStatus(e != nullptr ? "Loaded: " + e->originalFile.getFileName()
                           : "Ready.");
  }

  wasPlayingLastFrame = nowPlaying;
}
