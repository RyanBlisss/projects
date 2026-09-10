import requests
import speech_recognition as sr
from gtts import gTTS
import os


api_url = "https://www.speakatoo.com/api/v1/voiceapi"

api_key_speakatoo = "hW3TVtyxk9494bfca883ceb9e71789805cc92cc38tAdasUb43"


def recognize_and_repeat():
    r = sr.Recognizer()
    with sr.Microphone() as source:
        print("Povedz niečo...")
        audio = r.listen(source)

    try:
        text = r.recognize_google(audio, language="sk-SK")
        print("Povedal si: " + text)
        
        # Tento krok je voliteľný - môžete si zvoliť, či chcete použiť Speakatoo API alebo gTTS
        # Speakatoo API:
        data = {
            "username": "vladky@gmail.com",
            "password": "w3cbAlvAn.",
            "tts_title": "test",
            "ssml_mode": "0",
            "tts_engine": "neural",
            "tts_format": "mp3",
            "tts_text": text,
            "tts_resource_ids": "AevNLJ8wd89b0c29fbff4cf7c8c97d2d8bd0818afx5gHXZ2tC",
            "language": "Slovak",
            "synthesize_type": "save"
        }
        headers = {
            "X-API-KEY": api_key_speakatoo,
            "Content-Type": "application/json"
        }
        response = requests.post(api_url, json=data, headers=headers)

        if response.status_code == 200:
            response_data = response.json()
            mp3_url = response_data['tts_uri']
            mp3_response = requests.get(mp3_url)

            with open("response.mp3", "wb") as f:
                f.write(mp3_response.content)
            os.system("mpg321 response.mp3 > /dev/null 2>&1")
        else:
            print(f"Chyba: {response.status_code}")

        # gTTS:
        #tts = gTTS(text=text, lang="sk")
        #tts.save("response.mp3")
        #os.system("mpg321 response.mp3 > /dev/null 2>&1")

    except sr.UnknownValueError:
        print("Nerozumiem.")


if __name__ == "__main__":
    recognize_and_repeat()