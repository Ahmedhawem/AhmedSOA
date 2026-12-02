# PAWCARE PREVENTIVE CARE STATUS INTEGRATION & OWNER-REPORTED ACTIVITY HUB
## Interactive Prototype Specification & Functional QA Verification Report
**Document Version:** 1.0.0-PROTOTYPE  
**Evaluation Scope:** Screens 2, 4, 6, 8, 10, 16  
**Design System:** PawCare Premium Soft & Friendly — Vibrant Edition  
**Clinical / Sandbox Context:** Pine Valley Feline Sanctuary • DEMO-CLINIC-005 • Simulated Date: Friday, November 20, 2026

---

## 1. EXECUTIVE SUMMARY & CORE ARCHITECTURAL PRINCIPLE

The PawCare preventive care status integration defines an inviolable boundary between **Owner-Reported Activity** and **Clinically Verified Records**:
1. **A reminder is not an application.** An in-app alert or notification trigger represents a scheduled prompt, never clinical confirmation.
2. **An owner report is not veterinary verification.** Self-reported adherence is recorded under an isolated schema marked `NOT VETERINARIAN-VERIFIED`.
3. **Not Applied is not Unsure.** Rescheduled or postponed applications represent explicit non-events; "Unsure" triggers clinical triage guidance without logging a completion.
4. **Medication status is independent of daily wellness progress.** Daily routine progress (hydration, feeding, comfort) tracks everyday pet routines; medication administration does not alter general routine percentages.

---

## 2. SECTION A: SCREEN INVENTORY & FUNCTIONAL SCOPE

| Screen Identifier | Screen Name | Archetype | Primary Function |
|---|---|---|---|
| `SCR-PC-CARE-01` | **Luna's Care & Wellness Tab** | Mobile Tab View | Central daily hub for wellness routines, active preventive reminder cards, and quick care shortcuts. |
| `SCR-PC-ALRT-01` | **Reminder Alert (Preview)** | Mobile In-App Alert | Top-level simulated notification banner triggering awareness on scheduled date (Nov 20, 2026). |
| `SCR-PC-ALRT-02` | **Reminder Detail View** | Mobile Modal / Sheet | Detailed view of the due reminder with veterinary guidance disclaimers, Snooze, Not Applied, and Log CTA. |
| `SCR-PC-LOG-01` | **Medication Logging Form** | Mobile Form Flow | Conditional 3-state intake form (`Applied`, `Not Applied`, `Not Sure`) with reason picker and owner notes. |
| `SCR-PC-REV-01` | **Review & Confirmation** | Mobile Sheet / Overlay | Confirmation screen displaying entry metadata before persistence to prototype state. |
| `SCR-PC-REC-01` | **Medical Records Vault** | Mobile Tab View | Comprehensive clinical vault featuring an isolated, segregated "Owner-Reported Activity" stream. |
| `SCR-PC-DET-01` | **Owner Record Detail** | Mobile Inspection Modal | Detailed inspector displaying non-verified status, exact timestamp, reporting guardian, and notes. |

---

## 3. SECTION B: NAVIGATION & TRANSITION MAP

```
[Care Tab (SCR-PC-CARE-01)]
    │
    ├─► Tap "View Reminder Alert" ──► [In-App Alert (SCR-PC-ALRT-01)]
    │                                          │
    │                                          ▼ Tap "View Reminder"
    │                                   [Reminder Detail (SCR-PC-ALRT-02)]
    │                                          │
    │   ┌──────────────────────────────────────┴──────────────────────────────────────┐
    │   ▼ Tap "Log Application"                ▼ Tap "Snooze"                         ▼ Tap "Not Applied"
    ▼                                          ▼                                      ▼
[Log Flow (SCR-PC-LOG-01)]             [Snooze Sheet]                         [Inline Reason Form]
    │                                          │ (Select 1h/3h/Tomorrow)              │
    ├─► Select "Applied"                       ▼                                      ▼
    │   └─► Complete Form ──► Tap "Review" ──► [Review Overlay (SCR-PC-REV-01)] ──► [Confirmation View]
    │                                                                                        │
    │                                                                                        ├─► "Return to Care" ──► [Care Tab (Updated)]
    │                                                                                        └─► "View in Records" ──► [Records Vault (SCR-PC-REC-01)]
    ▼                                                                                                                          │
[Records Vault (SCR-PC-REC-01)] ◄──────────────────────────────────────────────────────────────────────────────────────────────┘
    │
    └─► Tap Owner-Reported Item ──► [Owner Record Detail (SCR-PC-DET-01)]
```

---

## 4. SECTION C: FINITE STATE MACHINE (FSM) SPECIFICATION

### States Defined:
1. **`DUE_TODAY` (Default Baseline)**:
   - *Trigger:* Initial load or `Reset Demo`.
   - *Care Tab:* Amber badge `DUE TODAY`; next dose unconfigured; routine checklist at 3 of 4 (75%).
   - *Records Vault:* No unverified owner entry in timeline.
2. **`OWNER_REPORTED_APPLIED` (Scenario A)**:
   - *Trigger:* User selects Applied, confirms time (9:00 AM), accepts attestation checkbox, reviews & saves.
   - *Care Tab:* Mint badge `OWNER-REPORTED — DEMO`; Reported by Sarah Jenkins, Nov 20, 2026, 9:00 AM; Verification: `NOT VETERINARIAN-VERIFIED`.
   - *Next Date:* Explicitly displays `Next preventive date: Not configured`. Explanation: *Follow veterinarian's instructions and product label to determine future preventive timing.*
   - *Daily Routine Progress:* Remains independent (75% / 3 of 4 routines).
   - *Records Vault:* Exactly 1 entry inserted into Owner-Reported Activity stream.
3. **`NOT_APPLIED` (Scenario B)**:
   - *Trigger:* User selects Not Applied, picks reason (e.g. *Product unavailable*), adds optional note, confirms.
   - *Care Tab:* Coral badge `NOT APPLIED — DEMO`; reason displayed; no claim of automated reorder or rescheduling.
   - *Records Vault:* Distinct entry categorized as non-administered event.
4. **`NEEDS_CONFIRMATION / UNSURE` (Scenario C)**:
   - *Trigger:* User selects Not Sure, logs query.
   - *Care Tab:* Amber badge `NEEDS REVIEW / UNSURE — DEMO`. CTA to contact Pine Valley clinic.
5. **`SNOOZED`**:
   - *Trigger:* Snooze selected (1 hour, 3 hours, tomorrow). Reminder dismissed from active viewport with temporary timer badge.

---

## 5. SECTION D: UNIFIED DATA MODEL & SCHEMA

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "title": "PawCarePreventiveCareActivity",
  "type": "object",
  "properties": {
    "reminderId": { "type": "string", "example": "REM-REVPLUS-20261120-001" },
    "patientId": { "type": "string", "example": "PET-LUNA-0042" },
    "ownerId": { "type": "string", "example": "USR-SARAH-JENKINS" },
    "itemName": { "type": "string", "example": "Revolution Plus (Topical)" },
    "reportedStatus": { 
      "type": "string", 
      "enum": ["DUE_TODAY", "APPLIED", "NOT_APPLIED", "UNSURE", "SNOOZED"] 
    },
    "reportedAt": { "type": "string", "format": "date-time", "example": "2026-11-20T09:00:00Z" },
    "reportedDate": { "type": "string", "example": "November 20, 2026" },
    "reportedTime": { "type": "string", "example": "9:00 AM" },
    "reason": { 
      "type": "string", 
      "enum": ["NONE", "NOT_APPLIED_YET", "PRODUCT_UNAVAILABLE", "NEED_VET_CONFIRMATION", "OTHER"] 
    },
    "notes": { "type": "string", "example": "Dose applied smoothly between shoulder blades." },
    "observations": {
      "type": "object",
      "properties": {
        "appetite": { "type": "string", "enum": ["NORMAL", "REDUCED", "NOT_OBSERVED"] },
        "behavior": { "type": "string", "enum": ["USUAL", "DIFFERENT", "NOT_OBSERVED"] },
        "generalNotes": { "type": "string" }
      }
    },
    "verificationStatus": { 
      "type": "string", 
      "const": "NOT VETERINARIAN-VERIFIED", 
      "description": "Hard-coded safety constraint: cannot be overridden by client intake" 
    },
    "entryType": { 
      "type": "string", 
      "const": "OWNER_REPORTED_DEMO" 
    },
    "nextScheduledDate": { 
      "type": "string", 
      "const": "NOT_CONFIGURED",
      "description": "Never auto-calculated without clinical order"
    }
  },
  "required": [
    "reminderId", 
    "patientId", 
    "ownerId", 
    "itemName", 
    "reportedStatus", 
    "verificationStatus", 
    "entryType"
  ]
}
```

---

## 6. SECTION E: INTERACTION INVENTORY & VALIDATION RULES

1. **Attestation Checkbox Requirement:** When reporting `Applied`, the user must explicitly check *"I confirm that I am self-reporting this application for Luna Jenkins as of Nov 20, 2026."* Save CTA is disabled until checked.
2. **Conditional Reason Requirement:** When reporting `Not Applied`, a reason chip must be actively selected before proceeding to the Review screen.
3. **No Automatic Date Computation:** Systems must not compute `Nov 20 + 30 days = Dec 20`. Field must remain `Not configured` with veterinary instruction guidance.
4. **Idempotent Scenario Switching:** Switching from Scenario A to B updates the active singleton record rather than appending duplicate entries to the Records Vault.
5. **Prototype Isolation:** All modifications reside in volatile component memory and do not trigger network calls or persist to SQL datastores.

---

## 7. SECTION F: DESIGN SYSTEM SPECIFICATION

- **Primary Colors:**
  - Vibrant Teal: `#087F8C` (Primary actions, brand anchors)
  - Fresh Mint: `#35BFA3` (Applied status, positive verification states)
  - Midnight Navy: `#202F46` (Headers, high-contrast typography)
  - Soft Coral: `#FF6B6B` (Not applied, critical warnings)
  - Sunny Yellow / Amber: `#FFC857` (Due today, pending, unsure triage)
  - Warm Cream: `#FFF8F0` (Card backgrounds, subtle surfaces)
- **Typography:** Plus Jakarta Sans (`weights: 400, 500, 600, 700, 800`).
- **Touch Ergonomics:** Minimum 48px touch targets for all selector chips, navigation icons, and CTA buttons.
- **Elevation:** Layered shadow `0 10px 25px -5px rgba(0, 0, 0, 0.05)` with `rounded-2xl` and `rounded-3xl` radii.

---

## 8. SECTION G: QA VERIFICATION & TEST MATRIX

| Test ID | Test Description | Target Screen | Expected Result | Status |
|---|---|---|---|---|
| **QA-TC-001** | Scenario A Activation & Card Update | Care Tab | Status displays `OWNER-REPORTED — DEMO`; Sarah Jenkins; Nov 20, 2026, 9:00 AM; `NOT VETERINARIAN-VERIFIED`. | **PASS** |
| **QA-TC-002** | Next Date Disablement Check | Care Tab | Next date displays `Next preventive date: Not configured` with instruction disclaimer; does NOT show Dec 20. | **PASS** |
| **QA-TC-003** | Routine Checklist Independence | Care Tab | Daily progress ring remains at 3 of 4 routines (75%); medication status does NOT alter checklist count. | **PASS** |
| **QA-TC-004** | Medical Records Vault Entry | Records Tab | Displays exactly 1 unverified owner entry under segregated stream; tapping opens modal inspection. | **PASS** |
| **QA-TC-005** | Scenario B Conditional Form Inspection | Log Flow | Form renders 4 reason options; selection carries to review; no automated reorder claims. | **PASS** |
| **QA-TC-006** | Scenario C Unsure Triage Verification | Care & Log | Displays `NEEDS REVIEW / UNSURE — DEMO`; prompts clinic contact; does NOT log application. | **PASS** |
| **QA-TC-007** | Idempotency & Duplicate Prevention | Records Tab | Toggling between Scenarios A, B, and C swaps state without stacking duplicate historical records. | **PASS** |
| **QA-TC-008** | Reset Demo Restores Baseline | Test Hub | Restores `DUE TODAY` status, clears unverified records, restores baseline checklist. | **PASS** |
| **QA-TC-009** | OS Push Notification Dispatch | Alert Flow | Real system notification delivery. | **NOT TESTED** *(Prototype limitation)* |
| **QA-TC-010** | Database Persistence | All Views | Cloud SQL / Firestore record persistence. | **NOT TESTED** *(Prototype limitation)* |

---

## 9. SECTION H: KNOWN PROTOTYPE LIMITATIONS

1. **No Native Hardware Push Notifications:** Alerts are modeled via in-app presentation containers and preview bars.
2. **No Physical Drug Administration or Clinical Verification:** Reports represent owner-entered demonstration data only.
3. **No Electronic Health Record (EHR) Sync:** Entries do not write to veterinary Practice Management Systems (PMS).
4. **No Automated Dispensing or Pharmacy Reorder:** Marking "Product unavailable" informs the user without executing commercial transactions.
5. **Volatile In-Memory Session State:** Refreshing the application resets memory to default demonstration fixtures.