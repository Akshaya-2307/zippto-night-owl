# Setup & Deployment Guide (Windows PowerShell)

## Local Development Prerequisites
- **Java:** JDK 17+ (`java -version`)
- **Apache Maven:** 3.9+ (`mvn -v`, or bundled IntelliJ Maven at `C:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.2\plugins\maven\lib\maven3\bin\mvn.cmd`)
- **MySQL Server:** 8.0 running on `localhost:3306`
- **Node.js:** 18+ (`node -v`, `npm -v`)

---

## Step 1: Configure Local Environment Variables (`.env`)
Copy `.env.example` to `.env` inside `zippto-analytics/` (already gitignored):
```powershell
Copy-Item .env.example .env
```
Local defaults in `.env` / `application.properties`:
```ini
DB_URL=jdbc:mysql://localhost:3306/zippto_night_owl?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Kolkata
DB_USERNAME=root
DB_PASSWORD=root
PORT=8085
ZIPPTO_DATASET_DIR=../../data/extracted
CORS_ORIGINS=http://localhost:5173,http://127.0.0.1:5173
```
> **Security Note:** Never expose database credentials in frontend `VITE_*` variables, and never use `root/root` in production.

---

## Step 2: Initialize MySQL 8 Schema & Indexes
```powershell
$mysql = "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
cmd /c "`"$mysql`" -h 127.0.0.1 -u root -proot < database\schema.sql && `"$mysql`" -h 127.0.0.1 -u root -proot < database\indexes.sql"
```
Verify all 12 tables were created:
```powershell
& $mysql -h 127.0.0.1 -u root -proot -e "USE zippto_night_owl; SHOW TABLES;"
```

---

## Step 3: Build, Test & Run Spring Boot Backend
```powershell
cd backend
mvn clean test
mvn spring-boot:run
```
*(If `mvn` is not on your `PATH`, invoke `& "C:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.2\plugins\maven\lib\maven3\bin\mvn.cmd"` instead.)*

Verify health endpoint:
```powershell
Invoke-RestMethod -Uri http://localhost:8085/api/health
```

---

## Step 4: Run Staged Dataset Ingestion
```powershell
Invoke-RestMethod -Method Post -Uri "http://localhost:8085/api/data/import?confirm=true"
Invoke-RestMethod -Uri http://localhost:8085/api/data/import-status
```
Expected verification counts:
- Raw rows: `340,249`
- Cleaned delivered orders: `316,981` (`29,343` post-launch night + `144,383` post-launch day + `143,255` pre-launch)
- Duplicate rows removed: `3,702`
- UTC raw rows detected: `102,224`
- Refunds linked: `10,005`
- Store-night cost rows: `896` (`16` night stores × `56` nights)

---

## Step 5: Build & Run React Frontend
```powershell
cd frontend
npm install
npm run build
npm run dev
```
Open `http://localhost:5173`.

---

## Production Deployment Separation
Activate the `prod` Spring profile (`SPRING_PROFILES_ACTIVE=prod`) so `application-prod.properties` enforces explicit environment secrets with zero fallback defaults:
- Set `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` (dedicated least-privilege MySQL user, never `root/root`).
- Set `ZIPPTO_ADMIN_API_KEY` to protect `/api/data/import` and `/api/data/upload` (clients must pass `X-Admin-Key`).
- Set `CORS_ORIGINS` to your production frontend origin (e.g. `https://bi.zippto.example.com`).
- On the frontend host (Vercel/Netlify), set `VITE_API_BASE_URL` to your deployed backend `/api` URL.
