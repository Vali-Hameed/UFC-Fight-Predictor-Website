

<div align="center">
  <h1>🏆 FightPicks</h1>
  <p><strong>A Full-Stack, AI-Powered Web Application for UFC Fight Analysis, Community Predictions, and Live Leaderboards.</strong></p>
  
![Java](https://img.shields.io/badge/Java-ED8B00?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![TypeScript](https://img.shields.io/badge/TypeScript-3178C6?style=flat-square&logo=typescript&logoColor=white)
![Next.js](https://img.shields.io/badge/Next.js-000000?style=flat-square&logo=nextdotjs&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-336791?style=flat-square&logo=postgresql&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-2496ED?style=flat-square&logo=docker&logoColor=white)
![Oracle](https://img.shields.io/badge/Oracle_VPS-F80000?style=flat-square&logo=oracle&logoColor=white)
![Resend](https://img.shields.io/badge/Resend-0070F3?style=flat-square&logo=resend&logoColor=white)
![JSoup](https://img.shields.io/badge/JSoup-FF4700?style=flat-square&logo=jsoup&logoColor=white)
![MailHog](https://img.shields.io/badge/MailHog-FF4700?style=flat-square&logo=mailhog&logoColor=white)
![JUnit](https://img.shields.io/badge/JUnit-25A2CD?style=flat-square&logo=junit&logoColor=white)
![Mockito](https://img.shields.io/badge/Mockito-FF4081?style=flat-square&logo=mockito&logoColor=white)
![Jest](https://img.shields.io/badge/Jest-323330?style=flat-square&logo=jest&logoColor=white)
![Framer Motion](https://img.shields.io/badge/Framer_Motion-D53F8C?style=flat-square&logo=framer&logoColor=white)
![Sonner](https://img.shields.io/badge/Sonner-25A2CD?style=flat-square&logo=sonner&logoColor=white)
![Bucket4j](https://img.shields.io/badge/Bucket4j-25A2CD?style=flat-square&logo=bucket4j&logoColor=white)
![Caffeine](https://img.shields.io/badge/Caffeine-25A2CD?style=flat-square&logo=caffeine&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-25A2CD?style=flat-square&logo=flyway&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring_Security-6DB33F?style=flat-square&logo=springsecurity&logoColor=white)
![Spring Data JPA](https://img.shields.io/badge/Spring_Data_JPA-6DB33F?style=flat-square&logo=springdatajpa&logoColor=white)
![Hibernate](https://img.shields.io/badge/Hibernate-6DB33F?style=flat-square&logo=hibernate&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-C71A36?style=flat-square&logo=apachemaven&logoColor=white)
![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat-square&logo=githubactions&logoColor=white)
</div>

<hr />

## 📖 Overview

The **UFC Fight Predictor** is a highly scalable, microservices-oriented web application designed to bring advanced machine learning analytics to MMA fans. 

Users can view upcoming UFC events, participate in community voting, discuss fights in the forum, and submit their own predictions to compete on a global leaderboard against a custom **FastAPI Machine Learning model**.

This repository (`UFC-Fight-Predictor-Website`) serves as the core monorepo, housing both the **Spring Boot REST API** and the **Next.js Web Frontend**. It operates in tandem with external Python scraping and ML microservices.

---

## ✨ Key Features

- 🤖 **AI Predictions Integration**: Connects to a dedicated ML microservice to provide confidence scores and predicted fight winners.
- 🥊 **UFC Fighter Profiles & Fuzzy Directory**: Dedicated `/fighters` directory and `/fighters/[slug]` profile pages featuring Tale of the Tape physicals, headshots (automatically reused on future fight cards at 0 API cost), UFC W-L-D records, KO/Sub/Dec finish breakdowns, win streaks, fight logs, and typo-/accent-/order-tolerant fuzzy search.
- 🏆 **Live UFC Champions, Top 15 & P4P Rankings**: Automatically synced daily (`06:00 UTC`) and after every full scrape from `ufc.com/rankings` (0 API quota), with sequential `#1`–`#15` rankings, fight-based division-move reconciliation, and cross-division rank badges (e.g., `#4 LHW`, `C (WW)`) across the fighter directory, profiles, upcoming/live fight cards, and Fight Simulator.
- 🎮 **Fight Simulator**: Interactive simulator with fighter headshots, rank/champion badges, and direct profile links allowing users to pit any two fighters from across divisions against each other.
- 🎨 **Modern & Dynamic UI**: Responsive, highly-interactive frontend leveraging **Framer Motion** for sleek animations and **Sonner** for real-time toast notifications.
- 🔐 **Robust Security**: Stateless JWT-based authentication featuring secure HttpOnly cookies, refresh token rotation, BCrypt password hashing, and strict XSS input sanitization via **JSoup**.
- 👤 **Advanced User Management**: Comprehensive profile editing, username changes with 90-day cooldowns, and full account deletion with automated data anonymization.
- 📊 **Dynamic Leaderboards**: Tracks All-Time, Per-Season (with automatic annual rollover), and Per-Event prediction accuracy, win streaks, and total points in real time.
- 🗣️ **Interactive Forums**: Dedicated discussion threads and community polling for every fight card.
- 🛡️ **Advanced Rate Limiting**: Token-bucket rate limiting implemented via `Bucket4j` and `Caffeine` caching to prevent abuse.
- ⚙️ **Admin Dashboard**: Secure control panel for managing users, roles, scraper failure logs, duplicate-event merging, full leaderboard recalculation, API-Sports quota/fighter catalog syncing (rate-limit-safe across all 12 men's & women's UFC divisions), zero-quota UFC rankings syncing, and triggering manual ML pre-warming or scraping tasks.
- ⚡ **3-Tier Live Results & Card Enrichment**: Polls live fights every 30s via ESPN with automatic fallback to **API-Sports MMA** (5-min quota-guarded polling + batched `/fights/results`, fighter headshots, and judges' scorecards) and a lightweight `ufc-scraper` `/trigger/live` final fallback.
- 📧 **Automated Emails**: Integrated **Resend** API for production email delivery (registration confirmation, resending verification links, and password resets), with MailHog configured for local development.

---

## 🏗️ Architecture

The application employs a decoupled, multi-repo microservices architecture to ensure scalability and separation of concerns.

```mermaid
flowchart LR
    subgraph ufc-app [Core Monorepo]
        UI[Next.js Frontend]
        API[Spring Boot Backend]
    end
    
    DB[(PostgreSQL)]
    ML[FastAPI ML Service]
    SCR[Python Scraper Service]

    UI -- REST / JWT --> API
    API -- JPA / Hibernate --> DB
    API -- HTTP Proxy --> ML
    SCR -- Authenticated REST --> API
```

### Microservice Ecosystem
1. **[UFC-Fight-Predictor-Website (This Repo)](https://github.com/Vali-Hameed/UFC-Fight-Predictor-Website)**: The primary application containing the user-facing web app and the central data management API.
2. **[UFC-Scraper](https://github.com/Vali-Hameed/UFC-Scraper)**: An isolated Python (BeautifulSoup/Playwright) worker that scrapes live UFC data and pushes updates to the core API securely via `X-Scraper-Key`.
3. **[UFC-Fight-Predictor](https://github.com/Vali-Hameed/UFC-Fight-Predictor)**: A separate Python FastAPI server hosting the trained prediction model.

---

## 📂 Repository Structure

```text
UFC-Fight-Predictor-Website/
├── backend/                  # Spring Boot Java Application
│   └── src/main/java/.../ufcfightpredictor/
│       ├── auth/             # JWT Authentication & Registration
│       ├── config/           # Spring Security & Rate Limiting Configurations
│       ├── fighters/         # Fighter Directory, Profiles, Fuzzy Search & UFC Rankings Sync
│       ├── ml/               # ML Service Integration & Pre-warming Logic
│       ├── models/           # JPA Entities
│       ├── results/          # Fight Result Scoring & Leaderboard Rollbacks
│       ├── rewards/          # Seasons, Badges & Full Leaderboard Recalculation
│       └── scraper/          # Scraper Ingestion, ESPN Live Poller & API-Sports Tier-2 Fallback
├── frontend/                 # Next.js 15 App Router Frontend
│   ├── app/                  # Pages, Routing, and Layouts
│   ├── components/           # Reusable React UI Components
│   └── lib/                  # Shared Types and API Fetch Utilities
├── docker/                   # Container Orchestration
│   └── docker-compose.dev.yml# Full stack local development environment
└── README.md                 
```

---

## 🚀 Local Development Setup

The entire stack is containerized for a frictionless developer experience. You do not need Java or Node.js installed locally—only Docker.

### 1. Prerequisites
- **Docker** and **Docker Compose** installed and running.

### 2. Environment Configuration
Copy the template to create your local environment variables:
```bash
cp .env.example .env
```
*(Ensure you modify the `JWT_SECRET` and `JWT_REFRESH_SECRET` in `.env` to be at least 32 characters long for HMAC-SHA algorithms. To enable optional API-Sports MMA Tier-2 live fallback & fighter headshots on the 100 req/day free tier, set `API_SPORTS_ENABLED=true` and `API_SPORTS_KEY=<your-key>`).*

### 3. Spin up the Stack
Run the following command from the root directory to build and start the database, backend, frontend, and mail server:

```bash
docker-compose -f docker/docker-compose.dev.yml up -d --build
```

### 4. Access the Application
Once the containers have finished booting (the Spring Boot API takes ~15 seconds to compile its dependencies on first run), the services will be available at:

- 🌐 **Web Frontend**: [http://localhost:3000](http://localhost:3000)
- 🔌 **Backend API**: [http://localhost:8080](http://localhost:8080)
- 🗄️ **Database**:  [http://localhost:5332](http://localhost:5332)
- 📨 **MailHog (Local Emails)**: [http://localhost:8025](http://localhost:8025)

You can monitor the logs at any time using:
```bash
docker-compose -f docker/docker-compose.dev.yml logs -f
```

---

## 🧪 Testing

The repository features comprehensive automated testing suites for both the frontend and backend.

### Backend Tests
The Spring Boot backend uses **JUnit 5**, **Mockito**, and **Spring Security Test**, running against an isolated **in-memory H2 database** to ensure a clean testing state.
To run the backend test suite:
```bash
cd backend
./mvnw test
```

### Frontend Tests
The Next.js frontend uses **Jest** and **React Testing Library** to validate UI components, auth flows, and state interactions.
To run the frontend test suite:
```bash
cd frontend
npm run test
# Or to generate a coverage report:
npm run test:coverage
```

---

## 🛠️ Tech Stack

### Frontend
- **Framework**: Next.js 15 (App Router)
- **Language**: TypeScript
- **Styling**: Tailwind CSS & Vanilla CSS modules

### Backend
- **Core**: Java 17, Spring Boot 3
- **Security**: Spring Security 6, JWT, Bucket4j
- **Data Access**: Spring Data JPA, Hibernate
- **Database Migrations**: Flyway
- **Email Delivery**: Resend API

### Infrastructure
- **Deployment**: Hosted on an **Oracle Virtual Private Server (VPS)**.
- **CI/CD**: Fully automated deployment pipelines using **GitHub Actions**. Includes:
  - **Production Deployment**: Triggers on pushes to `main`, rebuilding containers on the VPS via SSH.
  - **Staging Deployments**: Triggers on pull requests to `main`, spinning up an isolated staging environment with dynamic ports and a separate local database to prevent production collisions.
  - **Manual Rollbacks**: A `workflow_dispatch` action allowing instant fallbacks to specific commit hashes.
- **Database**: PostgreSQL 16
- **Containerization**: Docker & Docker Compose
- **Local Testing**: MailHog

---

## 🤝 Contributing

Contributions, issues, and feature requests are welcome! 
Feel free to check the [issues page](https://github.com/Vali-Hameed/UFC-Fight-Predictor-Website/issues) to see what we're currently working on.

If you are looking to run the full end-to-end environment locally, you will also need to clone and run the [UFC-Fight-Predictor](https://github.com/Vali-Hameed/UFC-Fight-Predictor) and [UFC-Scraper](https://github.com/Vali-Hameed/UFC-Scraper) repositories alongside this one.

---

<div align="center">
  <i>Developed by <a href="https://github.com/Vali-Hameed">Vali Hameed</a></i>
</div>
