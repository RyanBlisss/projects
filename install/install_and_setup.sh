#!/bin/bash

# Aktualizácia balíčkov
sudo apt-get update

# Inštalácia potrebných závislostí pre PortAudio
sudo apt-get install -y libasound2-dev

# Inštalácia PortAudio
wget http://portaudio.com/archives/pa_stable_v190600_20161030.tgz
tar -zxvf pa_stable_v190600_20161030.tgz
cd portaudio
./configure --without-jack
make
sudo make install

# Inštalácia mpg321 pre prehrávanie MP3
sudo apt-get install -y mpg321

# Spustenie setup.py pre inštaláciu Python knižníc
cd ..
pip install .

echo "Inštalácia dokončená."
echo "Teraz môžte spustiť vera.py"
