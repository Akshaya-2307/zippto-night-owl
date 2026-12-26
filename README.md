# Zippto – Night Owl Analytics & Business Intelligence Platform

Enterprise Business Intelligence, Unit Economics, and Experimentation platform evaluating Zippto's midnight-to-4 AM IST delivery launch across Bengaluru, Mumbai, Gurugram, and Hyderabad.

## Architecture

```mermaid
flowchart LR
  CSV["Raw Dataset (v1.1)<br/>340,249 order rows"] --> ING["Staged Spring Boot Ingestion<br/>Header/Type/FK Validation"]
  ING --> DB[("MySQL 8.0<br/>Normalized Schema<br/>12 Tables + Indexes")]
  DB --> API["Spring Boot 3.3.5 REST API<br/>Analytics · ITT Stats · Forecast · AI"]
  API --> UI["React 18 + Vite + Tailwind<br/>Recharts · 9 Enterprise BI Workspaces"]
```

## Tech Stack
- **Frontend:** React 18, Vite, JavaScript, Tailwind CSS (light + dark themes), Recharts, Framer Motion, Axios, React Router, Lucide Icons
- **Backend:** Java 17+, Spring Boot 3.3.5, Spring Web, Spring Data JPA, Hibernate, Spring Security, Apache Commons CSV & Math, Maven
- **Database:** MySQL 8.0 (`zippto_night_owl`)
- **Testing:** JUnit 5, Spring Test

## Quick Start (Windows PowerShell)

### 1. Configure Local Environment Variables
```powershell
Copy-Item .env.example .env
```
`.env` is gitignored. Never commit `.env` or production database credentials. For production deployments, activate `SPRING_PROFILES_ACTIVE=prod` (`application-prod.properties`), which enforces explicit secrets (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `ZIPPTO_ADMIN_API_KEY`, `CORS_ORIGINS`) with no defaults.

### 2. Initialize MySQL 8.0 Database
Using local MySQL 8 (`localhost:3306`, user `root`, password `root`):
```powershell
$mysql = "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
cmd /c "`"$mysql`" -h 127.0.0.1 -u root -proot < database\schema.sql && `"$mysql`" -h 127.0.0.1 -u root -proot < database\indexes.sql"
```

### 3. Build, Test & Run Spring Boot Backend
```powershell
cd backend
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
mvn clean test
mvn spring-boot:run
```
*(If `mvn` is not on your `PATH`, invoke `& "C:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.2\plugins\maven\lib\maven3\bin\mvn.cmd"`.)*

Verify backend health:
```powershell
Invoke-RestMethod -Uri http://localhost:8085/api/health
```

### 4. Run Staged Dataset Ingestion into MySQL
```powershell
Invoke-RestMethod -Method Post -Uri "http://localhost:8085/api/data/import?confirm=true"
Invoke-RestMethod -Uri http://localhost:8085/api/data/import-status
```
*(Or click **Run Staged Import** on the **Data Quality** page in the UI.)*

### 5. Build & Start React Frontend
```powershell
cd frontend
npm install
npm run build
npm run dev
```
Open `http://localhost:5173`.

## Key Business Definitions
- **Night order:** Placed `00:00:00`–`03:59:59` IST (after UTC → IST `+05:30` conversion).
- **Since launch:** `>= 2026-09-28 00:00:00` IST (Weeks 9–16).
- **On-time delivery:** `delivered_minutes <= promised_minutes` (`15 min` night, `10 min` day).
- **Refund attribution:** Negative `-R` rows normalized into `refunds` and joined by parent `order_id` so they always inherit the parent order's IST date, hour, and city.
- **Unit economics (`cost_sheet.json`):**
  - `Net revenue = 22% × (GMV − discount) + delivery fee`
  - `Contribution margin = Net revenue − rider cost − ₹7 packaging − store-night fixed cost (₹2,300/store-night across all 16 night-enabled stores, including zero-order store-nights)`
- **Experiment (ITT):** Uses ALL assigned users (`42,000` users: `21,098` `free_delivery` vs `20,902` `control`) as the denominator.

## Submission Deliverables & Documentation
- [Final Business Analysis Report (Markdown)](reports/business_analysis.md) & [PDF](reports/business_analysis.pdf)
- [One-Page CFO Decision Memo (Markdown)](reports/cfo_memo.md) & [PDF](reports/cfo_memo.pdf)
- [Data Quality Reconciliation Report](reports/data_quality_report.md)
- [Reference SQL Queries (12 Business Questions)](database/analytical_queries.sql)
- [API Documentation](docs/API_DOCUMENTATION.md)
- [Database Design](docs/DATABASE_DESIGN.md)
- [Setup Guide](docs/SETUP_GUIDE.md)

## Pre-Submission GitHub Checklist (Local Readiness)
1. Verify `.gitignore` excludes `.env`, `.env.*`, `node_modules/`, `target/`, `dist/`, and `*.zip` dataset archives before pushing.
2. Confirm no MySQL credentials or admin keys appear in tracked files (`git status` / `git grep`).
3. Confirm `mvn clean test` and `npm run build` pass locally and `reports/cfo_memo.pdf` + `reports/business_analysis.pdf` are up to date.
4. Initialize and push to your GitHub repository when ready (`git init`, `git add .`, `git commit`, `git remote add origin ...`, `git push`). Note: this workspace is prepared locally and has not yet been pushed or publicly deployed.
