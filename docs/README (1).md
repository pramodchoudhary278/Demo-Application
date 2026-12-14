# iA Monitor

iA Monitor is a multi-tenant SaaS server monitoring product built by **Programmers.io**. Programmers.io runs it as a **managed shared service** for client servers: many client organizations share one hosted Hub, and each client's data and users stay separated.

For now, iA Monitor monitors **IBM i servers only** (IBM i 7.4 TR5 or later). The Hub is platform-neutral, so collectors for Windows, Linux and other platforms can be added later.

This README gives the whole picture in one place. Each section links to a file in [`docs/`](docs/) with the full detail.

---

## Contents

1. [What iA Monitor does](#1-what-ia-monitor-does)
2. [The two parts](#2-the-two-parts)
3. [How it works end to end](#3-how-it-works-end-to-end)
4. [iA Collector IBMi](#4-ia-collector-ibmi)
5. [iA Hub](#5-ia-hub)
6. [Tech stack](#6-tech-stack)
7. [Users, roles and duties](#7-users-roles-and-duties)
8. [Client onboarding](#8-client-onboarding)
9. [Alerting](#9-alerting)
10. [iA Hub V1 scope](#10-ia-hub-v1-scope)
11. [Expected load](#11-expected-load)
12. [Key decisions and open questions](#12-key-decisions-and-open-questions)
13. [Repository documents](#13-repository-documents)

---

## 1. What iA Monitor does

For every monitored server, iA Monitor:

| Step | What happens |
|---|---|
| **Collects** | Gathers performance and system data on the server at a configurable polling interval (default: 1 minute). |
| **Stores** | Saves that data in the Hub as current snapshots and history. |
| **Shows** | Displays it on dashboards, with role-based access per client (tenant) and per user. |
| **Alerts** | Notifies people through integrations when thresholds are crossed or critical events occur, such as a message waiting for a reply on QSYSOPR. |
| **Acts** | Lets authorized operators send commands to a server (for example end, hold or release a job). |

## 2. The two parts

| Part | Runs where | Built with | Responsibility |
|---|---|---|---|
| **iA Collector IBMi** | Each client IBM i server, in its own subsystem `IACOLLECT` | RPGLE, SQL on Db2 for i, data queues | Collects data on schedule, runs commands sent by the Hub, watches QSYSOPR, sends everything to the Hub over HTTPS. |
| **iA Hub — backend** | Programmers.io cloud | Java 25, Spring Boot 4.2.0 | Collector API, validation, database writes, command queue, alerting, tenant and role checks, API for the frontend. |
| **iA Hub — frontend** | Browser | Angular 22 with SCSS | Dashboards, history, collector health, settings and schedules, sending commands to servers. |
| **Hub database** | Programmers.io cloud | PostgreSQL 18, Liquibase migrations | Snapshots, history, collector events and health, commands, tenants, users and roles. |

**Outbound only:** the collector opens every connection over HTTPS. The Hub never connects into a client network, so clients open no inbound firewall ports.

## 3. How it works end to end

```
 Client network                                 Programmers.io cloud
┌──────────────────────────────┐               ┌──────────────────────────────────────────┐
│ IBM i server                 │               │ iA Hub                                   │
│                              │   HTTPS       │                                          │
│  iA Collector IBMi           │  (outbound    │  Collector API ──► Ingest service ──┐    │
│  (subsystem IACOLLECT)       │   only)       │      ▲             │            ▼        │
│                              │ ────────────► │      │        Alert service  PostgreSQL 18│
│  schedule ─► workers ─►      │ POST send     │      │             │            ▲        │
│  IA_OUTBOX ─► IASEND ────────┼──────────────►│      │             ▼            │        │
│                              │ POST heartbeat│      │      Email / SMS / ...   │        │
│  IARECV (long poll) ◄────────┼───────────────│ GET get-requests                │        │
│                              │               │                                 │        │
└──────────────────────────────┘               │  Backend API ◄──────────────────┘        │
                                               │      ▲                                   │
                                               └──────┼───────────────────────────────────┘
                                                      │ HTTPS
                                               Web frontend (Angular, browser)
```

Data flows **up** from the collector and is written straight to the database. Settings and commands flow **down** only as replies to calls the collector makes.

1. **Collect.** The scheduler job `IACOLLECT` reads due entries from `IA_SCHEDULE` and queues the work. Workers collect the data and write it to `IA_OUTBOX`. A watch session on QSYSOPR writes message-wait events there too.
2. **Send.** `IASEND` reads `IA_OUTBOX` every 2 seconds and posts batches to `POST /collector/send`. Every 60 seconds it calls `POST /collector/heartbeat`.
3. **Accept.** The Collector API checks the collector's credentials, tenant and payload, then hands the batch to the ingest service.
4. **Store and alert.** The ingest service writes snapshots, history, collector events and collector health to PostgreSQL and checks alert rules. The alert service sends alerts through the configured integrations.
5. **Acknowledge.** The Hub returns a success acknowledgement once the batch is saved; the collector then deletes those rows from `IA_OUTBOX`. On failure, the collector keeps the rows for a set period (proposed 24 hours) so an engineer can request them again; then they are purged.
6. **View.** The frontend calls the Backend API, which checks tenant and role, reads the database and returns the data.
7. **Command.** A user's action is written to the command table with a priority. `IARECV`'s long poll on `GET /collector/get-requests` receives it; the result comes back through `IA_OUTBOX`.
8. **Configure.** Each heartbeat reply carries the current settings and schedule, which the collector saves to `IA_SETTING` and `IA_SCHEDULE`.

Users never talk to collectors directly; commands pass between them through the database. Every request is scoped to one tenant: the Collector API takes the tenant from the collector's credentials, the Backend API from the signed-in user.

→ Full detail: [docs/ARCHITECTURE.docx](docs/ARCHITECTURE.docx)

## 4. iA Collector IBMi

The lightweight component installed on each IBM i server, written in native RPGLE and running in its own subsystem, `IACOLLECT`. (IBM i object names are limited to 10 characters, hence `IACOLLECT`.)

**Duties**

- Collect performance and system data on schedule (default every 1 minute).
- Watch QSYSOPR and raise an event when a message is waiting for a reply (MSGW).
- Run commands from the Hub in priority order.
- Store everything in `IA_OUTBOX` until the Hub confirms it is saved (store and forward — nothing is lost if the Hub is unreachable).
- Send data in HTTPS batches and heartbeat every 60 seconds.
- Apply the settings and schedule received in each heartbeat reply.

**Main jobs and objects**

| Component | Role |
|---|---|
| `IACOLLECT` | Supervisor and scheduler job |
| `IARECV` | Long-poll job that receives Hub commands |
| `IAWORKQ` / `IAPINQ` | Keyed (priority) work queue / pinned work queue |
| `IAWRK01..n` / `IAWRKP` | Shared worker jobs / pinned worker job |
| QSYSOPR watch | Watch session + exit program for MSGW messages |
| `IA_SCHEDULE`, `IA_SETTING`, `IA_WORK`, `IA_OUTBOX` | Db2 tables for schedule, settings, work log and outgoing data |
| `IASEND` | Sends batches and heartbeats to the Hub |

Hub commands carry a priority that becomes the `IAWORKQ` key, so urgent commands overtake routine collection (key 50).

→ Full detail: [docs/IA_COLLECTOR_IBMI.docx](docs/IA_COLLECTOR_IBMI.docx)

## 5. iA Hub

The central part of iA Monitor: **frontend + backend + database**, hosted by Programmers.io.

**Duties**

- Receive and validate data from every collector; acknowledge each batch.
- Store snapshots, history, collector events and collector health.
- Push settings and schedules to collectors through the heartbeat reply.
- Queue commands with priority and deliver them through the long poll.
- Evaluate alert rules and send alerts.
- Authenticate users and enforce role-based access within each tenant.
- Serve dashboards, history, collector health, settings and schedules.
- Support client onboarding and audit every settings change.

**Components**

| Component | What it does |
|---|---|
| Collector API | `POST /collector/heartbeat`, `POST /collector/send`, `GET /collector/get-requests` |
| Ingest service | Writes validated batches to PostgreSQL; checks alert rules |
| Alert service | Sends alerts through the configured integrations |
| Backend API | Serves the frontend; authentication, tenant and role checks |
| Web frontend | Dashboards, history, collector health, settings, commands |
| Database | Tenants, users, roles, servers, settings, alert rules, monitoring data, commands |

→ Full detail: [docs/IA_HUB.docx](docs/IA_HUB.docx)

## 6. Tech stack

| Layer | Technology |
|---|---|
| **Collector (IBM i)** | RPGLE (ILE, free format), Db2 for i, data queues, `STRWCH` watch session; proposed: IBM i Services (QSYS2), `QSYS2.HTTP_POST`/`HTTP_GET`, JSON via Db2 JSON functions |
| **Backend** | Java 25, Spring Boot 4.2.0 (embedded Tomcat, virtual threads), Spring Web + Jackson, Validation, Security, Data JPA (Hibernate), Actuator, SLF4J + Logback, JUnit + Mockito |
| **Database** | PostgreSQL 18, Liquibase 5.0.4 |
| **Frontend** | Angular 22 + SCSS, Angular Material/CDK 22.3.2, AG Grid Community 36.3.0, ECharts 6.1.0 + ngx-echarts 22.0.0, Lucide for Angular 1.87.0 |
| **Frontend tooling** | angular-eslint 22.8.0, Prettier 3.10.2, Stylelint 18.2.0 |
| **Alert delivery** | SMTP email, Twilio SMS, Microsoft Teams, signed webhooks; ServiceNow and Jira planned |
| **Message queue** | None in V1 (RabbitMQ, Kafka or a managed queue possible later) |
| **Hosting** | To decide (Azure, AWS or other; containers) |

→ Versions and status of each choice: [docs/IA_HUB.docx](docs/IA_HUB.docx), [docs/IA_COLLECTOR_IBMI.docx](docs/IA_COLLECTOR_IBMI.docx)

## 7. Users, roles and duties

| Role | Side | Duties | Sees monitoring data | Can change settings |
|---|---|---|---|---|
| **Platform Admin** | Programmers.io | Registers clients and servers, creates client admins, assigns engineers to servers, manages client recipients, rule group templates and delivery providers | **No** | Yes (platform and client settings) |
| **PIO engineer** | Programmers.io | Monitors and operates assigned servers as **Viewer** or **Operator**; receives their alerts | Assigned servers only | Only with the **server settings right** for that server (Operators only) |
| **Client admin** | Client (optional, one per client) | Manages the client's own portal users | Own company's servers | Only if allowed: client-owned recipients and rule thresholds |
| **Client user** | Client | Views (or operates) the client's servers | Own company's servers (all or selected) | **Never** |

Key rules:

- Engineers are assigned **per server, not per client**, because one client can have servers on different platforms.
- Every active server must have **at least one engineer with the server settings right** (enforced in the database).
- On the client side, only the client admin can ever change settings, and only when the Platform Admin allows it.
- Every settings change is logged (who, when, what); client admin changes notify the assigned engineers.

→ Full detail: [docs/ROLES_AND_DUTIES.docx](docs/ROLES_AND_DUTIES.docx)

## 8. Client onboarding

1. **Platform Admin** registers the client (details, email domains, optional client admin).
2. **Platform Admin** registers each server → one-time collector code + install command; default settings are created.
3. **Platform Admin** assigns engineers to each server and grants at least one Operator the server settings right.
4. **Engineer** sets up the server: collections, intervals, IFS paths, queues, template groups and alert rules.
5. **Platform Admin** adds the client's alert recipients and links them to rules.
6. The **Clients** screen tracks progress: client registered → servers registered → engineers assigned → collectors connected → monitoring live.

## 9. Alerting

- Alert rules are set **per server**, built from shared **rule group templates**.
- Alerts fire when a threshold is crossed (with duration and severity) or a critical event arrives, such as a QSYSOPR message waiting for a reply.
- Delivery providers: **SMTP email**, **SMS via Twilio**, **Microsoft Teams**, **signed webhooks**; **ServiceNow** events and **Jira** tickets are planned.
- Recipients belong to a client (Programmers.io-owned or client-owned) and are linked to rules. Assigned engineers receive their servers' alerts by default.

## 10. iA Hub V1 scope

**In V1**

- IBM i monitoring through iA Collector IBMi.
- Collector API (heartbeat, send with acknowledgement, long-poll commands) with per-collector token authentication.
- Snapshots, history, QSYSOPR events and collector health.
- Dashboards for engineers and the client portal (My Systems, Server dashboard).
- Operator commands (end, hold, release jobs) once the client approves actions.
- Per-server alert rules from templates; email, SMS, Teams and webhook delivery.
- Full role model, client onboarding flow, settings audit and change notifications.

**Not in V1**

- Collectors for Windows, Linux or other platforms.
- A message queue in front of the database.
- AG Grid Enterprise features.

**To confirm:** ServiceNow and Jira integrations.

→ Full detail, including screens: [docs/HUB_V1_SCOPE.docx](docs/HUB_V1_SCOPE.docx)

## 11. Expected load

20–30 servers in the first year. At the default 1-minute interval each server makes up to 4 writes per minute.

| Servers | Per minute | Per second | Per day | Per year |
|---|---|---|---|---|
| 20 | 80 | 1.3 | 115,200 | ~42 million |
| 30 | 120 | 2.0 | 172,800 | ~63 million |

Counts are before batching — a light load for one Spring Boot instance and PostgreSQL 18.

## 12. Key decisions and open questions

**Decided**

- Outbound-only HTTPS from collector to Hub; no inbound ports at the client.
- Settings delivered in the heartbeat reply; commands delivered by long poll.
- Store and forward on the server; rows deleted only after a success acknowledgement.
- Direct database writes in V1, no message queue.
- Hub stack: Java 25 / Spring Boot 4.2.0, Angular 22, PostgreSQL 18.

**Still open**

- Hosting provider, email service and identity provider.
- How tenants are separated in the database.
- Size per write and history retention period.
- Failed-batch retention on the collector (proposed 24 hours).
- Collector HTTPS client, data collection method and authentication details (proposed, to confirm).

→ Full list: [docs/DECISIONS_AND_OPEN_QUESTIONS.docx](docs/DECISIONS_AND_OPEN_QUESTIONS.docx)

## 13. Repository documents

```
README.md                              ← you are here: whole product overview
docs/
├── ARCHITECTURE.docx                    End-to-end flow, acknowledgement and retention, load
├── IA_HUB.docx                          iA Hub: components, duties, tech stack, screens
├── IA_COLLECTOR_IBMI.docx               iA Collector IBMi: jobs, queues, tables, duties, install
├── ROLES_AND_DUTIES.docx                Roles, settings rights, onboarding flow
├── HUB_V1_SCOPE.docx                    What is in and out of iA Hub V1
├── DECISIONS_AND_OPEN_QUESTIONS.docx    Decisions log and open items
└── GLOSSARY.docx                        Terms and abbreviations
```

## Source documents

These files summarize the living design documents for developers:

- iA Monitor — Architecture Overview: https://claude.ai/artifact/ASgh3ZCzCHmsXXDFQmNvsK
- iA Hub – roles, edit rights and client onboarding (iA Monitor project doc, decided 8–9 Dec 2026)

The Architecture Overview still uses the older names (`/agent/...` paths, subsystem `IAAGENT`). This repo uses the collector names (`/collector/...`, `IACOLLECT`). Other than naming, if these files and the living documents disagree, update these files to match.

_Last updated: 10 Dec 2026_
