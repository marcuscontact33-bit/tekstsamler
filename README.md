# Tekstsamler

Android-app (Samsung Galaxy S25 m.fl., Android 11+) der henter al tekst fra et
eller flere websites og samler dem i en zip-fil med ét Word-dokument pr. website
(teksten side for side).

- Tilføj websites, giv evt. zip-filen et navn, vælg højst antal sider pr. website
  (standard 1000) og tryk **Start**.
- Tæller hvor mange gange hvert ord bruges: top 100 forrest i hvert dokument og den fulde
  ordliste som CSV (åbner i Excel/Google Sheets). Småord kan udelades.
- Finder sitets skabeloner (Skabelon 1, 2, 3 …): én kopi af hver skabelon med markering af hvor
  brugerens tekst står, og derefter den brugerskrevne tekst fra alle sider med samme skabelon. Kommentarer/anmeldelser fra besøgende markeres.
- Henter flere sider samtidig (standard 4 pr. website) og flere websites samtidig (standard 3).
- Deler sitet op i afsnit ud fra adresserne (fx /forum/biler/, /annonce/) og henter højst
  5000 sider pr. afsnit. Store websites bliver delt i ét dokument pr. afsnit.
- Kan nøjes med en del af et site: skriv fx forum.dk/biler/ for kun at hente /biler/.
- Kører i baggrunden – du kan slukke skærmen. **Stop og gem** gemmer det hentede indtil da.
- Zip-filen gemmes i **Overførsler/Tekstsamler** (med en oversigt.txt) og kan åbnes eller deles direkte fra appen.
- Du kan også dele en side fra Chrome/Samsung Internet til Tekstsamler, så tilføjes den til listen.

APK'en bygges automatisk af GitHub Actions ved hvert push og lægges under
**Releases → nyeste → Tekstsamler.apk**.

`hjemmeside_til_dokument.py` er samme funktion som Python-program til computeren.
