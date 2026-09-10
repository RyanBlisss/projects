import pyaudio
import wave

# Inicializujte PyAudio
p = pyaudio.PyAudio()

# Nastavte index konkrétneho mikrofónu na 9
selected_device_index = 9

# Nastavte parametre nahrávania
CHUNK = 1024
FORMAT = pyaudio.paInt16
CHANNELS = 1
RATE = 44100
RECORD_SECONDS = 5
WAVE_OUTPUT_FILENAME = "output.wav"

# Vytvorte nahrávací stream s vybraným mikrofónom
stream = p.open(format=FORMAT,
                channels=CHANNELS,
                rate=RATE,
                input=True,
                input_device_index=selected_device_index,
                frames_per_buffer=CHUNK)

print("Nahrávam...")

frames = []

# Nahrávajte zvuk
for _ in range(0, int(RATE / CHUNK * RECORD_SECONDS)):
    data = stream.read(CHUNK)
    frames.append(data)

print("Nahrávanie dokončené")

# Zastavte stream a zrušte PyAudio
stream.stop_stream()
stream.close()
p.terminate()

# Zastavte stream a zrušte PyAudio
stream.stop_stream()
stream.close()
p.terminate()

# Uložte nahrávku do súboru output.wav
wf = wave.open(WAVE_OUTPUT_FILENAME, 'wb')
wf.setnchannels(CHANNELS)
wf.setsampwidth(p.get_sample_size(FORMAT))
wf.setframerate(RATE)
wf.writeframes(b''.join(frames))
wf.close()

print(f"Nahrávka uložená do súboru {WAVE_OUTPUT_FILENAME}")
