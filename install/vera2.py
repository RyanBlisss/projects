# -*- coding: utf-8 -*-

import sqlite3
import sys
import os
import openai
import speech_recognition as sr
import re
import requests
from gtts import gTTS
from collections import deque
import json

print("""

================ made by iControl


██    ██ ███████ ██████   █████  
██    ██ ██      ██   ██ ██   ██ 
██    ██ █████   ██████  ███████ 
 ██  ██  ██      ██   ██ ██   ██ 
  ████   ███████ ██   ██ ██   ██ 
                                 

======================= AI Dôvera

""")

# first run sa pouziva aby si mohol hned rozpravat sa s verou
first_run = True

# nastavenie speakatoo API URL
api_url = "https://www.speakatoo.com/api/v1/voiceapi"

# zadajte vaše kľúče
openai.api_key = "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"
api_key_speakatoo = "hW3TVtyxk9494bfca883ceb9e71789805cc92cc38tAdasUb43"


os.system("touch conversation_history.db")

# data pre TTS od speakatoo
def speak(text):
    conn = sqlite3.connect('conversation_history.db')
    c = conn.cursor()
    c.execute("SELECT value FROM Voice")
    voice_setting = c.fetchone()[0]

    fname = "response.mp3"

    if voice_setting == 0:  # Speakatoo API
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
        response = requests.post(api_url, json=data, headers=headers)

        if response.status_code == 200:
            response_data = response.json()
            mp3_url = response_data['tts_uri']
            mp3_response = requests.get(mp3_url)

            with open(fname, "wb") as f:
                f.write(mp3_response.content)
            os.system(f"mpg321 {fname} > /dev/null 2>&1")
        else:
            print(f"Chyba: {response.status_code}")

    elif voice_setting == 1:  # Google TTS (gTTS)
        tts = gTTS(text=text, lang="sk")
        tts.save(fname)
        os.system(f"mpg321 {fname} > /dev/null 2>&1")
    conn.commit()
    conn.close()

# Nastavenie hlavičiek požiadavky
headers = {
    "X-API-KEY": api_key_speakatoo,
    "Content-Type": "application/json"
}

# načítame históriu konverzácie z databázy a uložíme ju do listu
conn = sqlite3.connect('conversation_history.db')
c = conn.cursor()

c.execute('DROP TABLE IF EXISTS conversation_history')

c.execute('''
    CREATE TABLE IF NOT EXISTS conversation_history (
        id INTEGER PRIMARY KEY,
        role TEXT NOT NULL,
        message TEXT NOT NULL
    )
''')
c.execute('''
    CREATE TABLE IF NOT EXISTS VeraMemory (
        id INTEGER PRIMARY KEY,
        message TEXT NOT NULL
    )
''')
c.execute('''
    CREATE TABLE IF NOT EXISTS Profil (
        id INTEGER PRIMARY KEY,
        parameter TEXT NOT NULL,
        hodnota TEXT NOT NULL
    )
''')
          
c.execute('''
    CREATE TABLE IF NOT EXISTS Voice (
        id INTEGER PRIMARY KEY,
        value INTEGER NOT NULL
    )
''')

# Skontrolujte, či tabuľka obsahuje nejaké hodnoty, ak nie, vložte predvolenú hodnotu 0 (Speakatoo API)
c.execute("SELECT COUNT(*) FROM Voice")
if c.fetchone()[0] == 0:
    c.execute("INSERT INTO Voice (value) VALUES (0)")


c.execute('''SELECT message FROM VeraMemory''')
VeraMemory = [row[0] + "\n" for row in c.fetchall()]  # Pridanie nového riadku

c.execute('''SELECT role, message FROM conversation_history''')
conversation = deque(maxlen=3)
for row in c.fetchall():
    conversation.append(f"{row[0]}: {row[1]}\n")  # Pridanie nového riadku

c.execute('''SELECT parameter, hodnota FROM Profil''')
profil = [f"{row[0]}: {row[1]}" for row in c.fetchall()]

c.execute('''SELECT hodnota FROM Profil WHERE parameter="meno"''')
row = c.fetchone()
menoUzivatela = row[0] if row else ""

with open("memory.txt", "w") as f:
    f.write("".join(VeraMemory) + "\n\n\n" + "".join(conversation))

conn.commit()
conn.close()

while True:
    if first_run:
        pass
    else:
        r = sr.Recognizer()
        with sr.Microphone() as source:
            r.adjust_for_ambient_noise(source, duration=1)
            try:
                audio = r.listen(source)
            except sr.WaitTimeoutError:
                continue

    try:
        try:
            message = r.recognize_google(audio, language="sk-SK")
        except:
            message = None
        if message == "":
            continue
        elif first_run or "zapni sa" in message.lower():
            if first_run:
                message = "Ahoj Igor!"
                print("AI: Ahoj Igor!")
                speak("Ahoj Igor!")
                conversation.append(f"AI: {message}")
            else:
                print("AI: Som tu! Pýtaj sa.")
                speak("Som tu! Pýtaj sa.")
            first_run = False
            while True:
                r = sr.Recognizer()
                with sr.Microphone() as source:
                    r.adjust_for_ambient_noise(source, duration=1)
                    try:
                        audio = r.listen(source, 5)
                    except sr.WaitTimeoutError:
                        continue

                try:
                    message = r.recognize_google(audio, language="sk-SK")
                    print(f"povedal si: {message}")
                    if message == "":
                        continue
                    elif "objedn" in message.lower():
                        # ...
                        # Zmeny v podmienke "objedn"
                        # ...
                        response = openai.ChatCompletion.create(
                            model="gpt-3.5-turbo",
                            messages=[
                                # ...
                            ],
                            max_tokens=150,
                            n=1,
                            temperature=0.9
                        )
                        message = response['choices'][0]['message']['content']

                        try:
                            json_response = json.loads(message)
                            appointment_time = json_response["cas"]
                            doctor_name = json_response["meno doktora"]
                            is_positive = json_response["text"].lower() in ["áno", "ano", "áno, môžete", "ano, môžete", "áno, to je možné", "ano, to je možné"]

                            print("AI: Dátum a čas stretnutia:", appointment_time)
                            print("AI: Meno doktora:", doctor_name)
                            print("AI: Je odpoveď pozitívna?", is_positive)

                            conn = sqlite3.connect('conversation_history.db')
                            c = conn.cursor()
                            c.execute("INSERT INTO conversation_history (role, message) VALUES (?, ?)", ('AI', json.dumps(json_response).strip()))

                            conn.commit()
                            conn.close()

                            speak(json_response["text"])

                        except json.JSONDecodeError:
                            print("AI: Odpoveď nie je vo formáte JSON, prosím zopakujte požiadavku.")

                        sys.stdout.flush()
                        print("=" * 50)
                    elif "vypni" in message.lower() or "ukončiť" in message.lower() or "stop" in message.lower():
                        print("AI: OK, ale som urazená!")
                        speak("OK, ale som urazená!")
                        conn = sqlite3.connect('conversation_history.db')
                        c = conn.cursor()
                        c.execute('''
                            CREATE TABLE IF NOT EXISTS conversation_history (
                                id INTEGER PRIMARY KEY,
                                role TEXT NOT NULL,
                                message TEXT NOT NULL
                            )
                        ''')
                        for message in conversation:
                            c.execute('''INSERT INTO conversation_history (role, message) VALUES (?, ?)''',
                                    (message.split(':')[0], message.split(':')[1]))
                        
                        c.execute('''DELETE FROM VeraMemory''')
                        
                        for message in VeraMemory:
                            c.execute('''INSERT INTO VeraMemory (message) VALUES (?)''', (message,))
                        conn.commit()
                        conn.close()
                        break
                    elif "zapamätaj si" in message.lower():
                        try:
                            message = message.replace("veľa zapamätaj si ", "")
                        except:
                            try:
                                message = message.replace("Vera zapamätaj si " , "")
                            except:
                                message = message.replace("Zapamätaj si ", "")
                        VeraMemory.append(message)
                        conn = sqlite3.connect('conversation_history.db')
                        c = conn.cursor()
                        c.execute('''DELETE FROM VeraMemory''')
                        for message in VeraMemory:
                            c.execute('''INSERT INTO VeraMemory (message) VALUES (?)''', (message,))
                        
                        conn.commit()
                        conn.close()
                    else:
                        conn = sqlite3.connect('conversation_history.db')
                        c = conn.cursor()
                        c.execute('''INSERT INTO conversation_history (role, message) VALUES (?, ?)''', ('User', message.strip()))

                        conn.commit()
                        conn.close()
                        conversation.append(f"You: {message}")
                        conversation.popleft()
                        message = f"{VeraMemory}" + '\n'.join(conversation) + f"\n{VeraMemory}\nVera: "
                        response = openai.ChatCompletion.create(
                            model="gpt-3.5-turbo",
                            messages=[
                                {"role": "system", "content": f"Voláš sa Vera a si vytvorená spoločnosťou Dôvera. Tvoj uživatel sa volá {menoUzivatela}. Vyrobil ťa Vladimír Taraba a jeho syn Tomáško Taraba. Ale nepomýl sa, Vladimír Taraba a Tomáško Taraba nevytvorili Dôveru, iba teba. Si osobná asistentka zdravia.\
                                Profil uživatela {menoUzivatela}:\n\n---\n" + "\n".join(profil) + "\n\n---\n\n"},
                                {"role": "user", "content": message}
                            ],
                            max_tokens=150,  # zníženie max. počtu tokenov
                            n=1,             # vráti len jednu odpoveď
                            temperature=0.9
                        )
                        message = response['choices'][0]['message']['content']
                        if len(message) >= 320:  # kontrola dĺžky odpovede AI
                            truncated_message = message[:317] + ''
                            last_punctuation = re.search(r'[.!?]', truncated_message[::-1])
                            if last_punctuation:
                                message = truncated_message[:-(last_punctuation.start())] + ''
                            else:
                                message = truncated_message
                        conn = sqlite3.connect('conversation_history.db')
                        c = conn.cursor()
                        c.execute('''INSERT INTO conversation_history (role, message) VALUES (?, ?)''', ('User', message.strip()))

                        conn.commit()
                        conn.close()
                        conversation.append(f"AI: {message}")
                        if "Vera: " in message.lower():
                            message = message.replace("Vera: ", "")
                        elif "AI: " in message.lower():
                            message = message.replace("AI: ", "")
                        print("AI:", message)
                        # Posielanie požiadavky POST na API
                        speak(message)
                        sys.stdout.flush()
                        print("=" * 50)
                except sr.RequestError:
                    print("Prepáčte, došlo k chybe pri spracovaní požiadavky.")
                except Exception as e:
                    print(f"Prepáčte, došlo k chybe: {e}")
        elif "vypni" in message.lower() or "ukončiť" in message.lower() or "stop" in message.lower():
            conn = sqlite3.connect('conversation_history.db')
            c = conn.cursor()
            c.execute('''
                CREATE TABLE IF NOT EXISTS conversation_history (
                    id INTEGER PRIMARY KEY,
                    role TEXT NOT NULL,
                    message TEXT NOT NULL
                )
            ''')
            for message in conversation:
                c.execute('''INSERT INTO conversation_history (role, message) VALUES (?, ?)''',
                        (message.split(':')[0], message.split(':')[1]))
            
            c.execute('''DELETE FROM VeraMemory''')
            
            for message in VeraMemory:
                c.execute('''INSERT INTO VeraMemory (message) VALUES (?)''', (message,))
            conn.commit()
            conn.close()
            sys.exit()
    except sr.RequestError:
        pass
    except Exception as e:
        pass
