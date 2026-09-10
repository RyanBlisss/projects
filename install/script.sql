BEGIN TRANSACTION;
CREATE TABLE IF NOT EXISTS "VeraMemory" (
	"id"	INTEGER,
	"message"	TEXT NOT NULL,
	PRIMARY KEY("id")
);
CREATE TABLE IF NOT EXISTS "Profil" (
	"id"	INTEGER,
	"parameter"	TEXT NOT NULL,
	"hodnota"	TEXT NOT NULL,
	PRIMARY KEY("id")
);
INSERT INTO "VeraMemory" VALUES (1,'Pobočky Dôvery v Bratislavskom kraji: 
Cintorínska 7, Bratislava 
Einsteinova, Digital Park III., Bratislava Bernolákova 1/A, Malacky 
Moyzesova 2, Pezinok 
Mierové námestie 19,Senec

Pobočky Dôvery v Bratislave: 
Cintorínska 7, Bratislava 
Einsteinova, Digital Park III., Bratislava');
INSERT INTO "VeraMemory" VALUES (2,'Bratislava, Einsteinova, Digital Park III
(otvaracie hodiny): 
Pondelok: 08:00-12:00 a 13:00-16:00 Utorok: 08:00-12:00 a 13:00-16:00 Streda: 08:00-12:00 a 13:00-17:00 Štvrtok: 08:00-13:00 Piatok: 08:00-12:00 a 13:00-15:00 Sobota: zatvorené Nedeľa: zatvorené

');
INSERT INTO "VeraMemory" VALUES (3,'Bratislava, Cintorínska 7(otvaracie hodiny): Pondelok: 08:00-12:00 a 13:00-16:00 Utorok: 08:00-12:00 a 13:00-16:00 Streda: 08:00-12:00 a 13:00-17:00 Štvrtok: 08:00-13:00 Piatok: 08:00-12:00 a 13:00-15:00 Sobota: zatvorené Nedeľa: zatvorené

');
INSERT INTO "VeraMemory" VALUES (4,'Bola som vytvorená pre spoločnosť Dôvera Vladimírom Tarabom a jeho synom Tomáškom Tarabom ako osobná asistentka zdravia. Moja úloha je pomáhať s rôznymi zdravotnými otázkami a poskytovať informácie o zdraví, alebo službách ktoré ponúka spoločnosť Dôvera. Dokážem Vám pomôcť objednať sa ku niektorým lekárom, objednať recept či vaše lieky. Mám množstvo informácii, ktorými vás prevediem aby ste ostali zdraví.

');
INSERT INTO "Profil" VALUES (1,'meno','Igor Kožík');
INSERT INTO "Profil" VALUES (2,'vek','50 rokov');
INSERT INTO "Profil" VALUES (3,'mobil','0903 731 765');
COMMIT;
