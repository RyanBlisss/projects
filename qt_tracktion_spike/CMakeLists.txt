cmake_minimum_required(VERSION 3.22)
project(QtTracktionSpike VERSION 0.1 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# ---- Qt (Homebrew) ----
set(CMAKE_AUTOMOC ON)
find_package(Qt6 REQUIRED COMPONENTS Core Gui Qml Quick QuickControls2 Multimedia)

# ---- JUCE + Tracktion Engine ----
# Tracktion ships as JUCE modules; its own modules/CMakeLists registers them
# under the `tracktion::` alias namespace.
add_subdirectory(tracktion_engine/modules/juce EXCLUDE_FROM_ALL)
add_subdirectory(tracktion_engine/modules EXCLUDE_FROM_ALL)

add_executable(spike
    src/main.cpp
    src/AudioEngine.cpp
    src/AudioEngine.h
    src/WaveformImageProvider.cpp
    src/WaveformImageProvider.h
    src/VideoThumbnailImageProvider.cpp
    src/VideoThumbnailImageProvider.h)

target_compile_definitions(spike PRIVATE
    SPIKE_QML_DIR="${CMAKE_CURRENT_SOURCE_DIR}/qml"

    # Headless JUCE: no splash, no app window of its own.
    JUCE_STANDALONE_APPLICATION=1
    JUCE_USE_CURL=0
    JUCE_WEB_BROWSER=0
    JUCE_MODAL_LOOPS_PERMITTED=1  # needed for MessageManager::runDispatchLoopUntil
    JUCE_DISPLAY_SPLASH_SCREEN=0
    TRACKTION_ENABLE_TIMESTRETCH_SOUNDTOUCH=1

    # Real VST3/AU hosting (scan, instantiate, native editor windows). Off by
    # default in JUCE — without these, juce_audio_processors.h still compiles,
    # but VST3PluginFormat/AudioUnitPluginFormat simply don't exist (gated out
    # by JUCE_INTERNAL_HAS_VST3/_AU in juce_PluginFormatDefs.h), which fails
    # at the call site with a confusing "no such type" rather than a clear
    # "hosting is disabled" error.
    JUCE_PLUGINHOST_VST3=1
    JUCE_PLUGINHOST_AU=1)

target_link_libraries(spike PRIVATE
    Qt6::Core
    Qt6::Gui
    Qt6::Qml
    Qt6::Quick
    Qt6::QuickControls2
    Qt6::Multimedia

    tracktion::tracktion_engine
    juce::juce_audio_utils
    juce::juce_audio_devices
    juce::juce_dsp

    juce::juce_recommended_config_flags
    juce::juce_recommended_lto_flags)
