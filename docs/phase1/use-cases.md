# PawCare — Cas d'utilisation et diagramme UML

## 1. Diagramme UML complet des cas d'utilisation

```mermaid
flowchart LR
    Visitor["Visiteur"]
    Owner["Propriétaire (OWNER)"]
    Vet["Vétérinaire (VETERINARIAN)"]
    Admin["Administrateur (ADMIN)"]

    subgraph PawCare["Système PawCare"]
        UC01(["CU-01 : Créer un compte propriétaire"])
        UC02(["CU-02 : S'authentifier"])

        UC03(["CU-03 : Gérer ses animaux (CRUD)"])
        UC04(["CU-04 : Consulter dossier médical et vaccins"])
        UC05(["CU-05 : Enregistrer soins, vaccins et traitements"])
        UC06(["CU-06 : Demander / Annuler un RDV (SOAP)"])
        UC07(["CU-07 : Consulter / Accepter / Refuser / Annuler RDV (SOAP)"])

        UC08(["CU-08 : Consulter / Rechercher adoptions approuvées"])
        UC09(["CU-09 : Publier / Modifier / Clôturer une annonce d'adoption"])
        UC10(["CU-10 : Envoyer / Annuler une demande d'adoption"])
        UC11(["CU-11 : Accepter / Refuser une demande d'adoption"])

        UC12(["CU-12 : Consulter / Rechercher signalements approuvés"])
        UC13(["CU-13 : Déclarer un animal perdu ou trouvé"])
        UC14(["CU-14 : Mettre à jour statut signalement"])

        UC15(["CU-15 : Gérer comptes utilisateurs"])
        UC16(["CU-16 : Gérer profils vétérinaires"])
        UC17(["CU-17 : Modérer adoptions et signalements"])
        UC18(["CU-18 : Consulter les statistiques principales"])

        UC_XML(["CU-XML : Valider et interroger référentiel XML/XPath"])
    end

    Visitor --> UC01
    Visitor --> UC02
    Visitor --> UC08
    Visitor --> UC12

    Owner --> UC02
    Owner --> UC03
    Owner --> UC04
    Owner --> UC06
    Owner --> UC08
    Owner --> UC09
    Owner --> UC10
    Owner --> UC11
    Owner --> UC12
    Owner --> UC13
    Owner --> UC14

    Vet --> UC02
    Vet --> UC04
    Vet --> UC05
    Vet --> UC07
    Vet --> UC08
    Vet --> UC12

    Admin --> UC02
    Admin --> UC15
    Admin --> UC16
    Admin --> UC17
    Admin --> UC18

    UC03 -.->|"«include»"| UC02
    UC03 -.->|"«include»"| UC_XML
    UC04 -.->|"«include»"| UC02
    UC04 -.->|"«include»"| UC_XML
    UC05 -.->|"«include»"| UC02
    UC06 -.->|"«include»"| UC02
    UC07 -.->|"«include»"| UC02
    UC09 -.->|"«include»"| UC02
    UC09 -.->|"«include»"| UC_XML
    UC10 -.->|"«include»"| UC02
    UC11 -.->|"«include»"| UC02
    UC13 -.->|"«include»"| UC02
    UC13 -.->|"«include»"| UC_XML
    UC14 -.->|"«extend» (par auteur)"| UC13
    UC15 -.->|"«include»"| UC02
    UC16 -.->|"«include»"| UC02
    UC17 -.->|"«include»"| UC02
    UC18 -.->|"«include»"| UC02
```

---

## 2. Description détaillée des cas d'utilisation

### CU-01 & CU-02 — Inscription et authentification (REST)
| Élément | Description |
| :--- | :--- |
| **Acteurs** | Visiteur (CU-01, CU-02), Propriétaire, Vétérinaire, Administrateur (CU-02) |
| **Préconditions** | CU-01 : email valide non encore utilisé. CU-02 : compte existant et `active = true`. |
| **Scénario nominal** | 1. L'utilisateur soumet son formulaire (inscription ou email + mot de passe).<br>2. Le serveur valide les champs, hache le mot de passe avec BCrypt (CU-01) ou vérifie le hash BCrypt (CU-02).<br>3. Le compte `OWNER` est créé (CU-01) ou un jeton d'authentification signé + rôle est retourné (CU-02). |
| **Exceptions / Validations** | Email déjà existant (`409 Conflict`), champs invalides (`400 Bad Request`), mot de passe incorrect (`401 Unauthorized`), compte désactivé (`403 Forbidden`). |

### CU-03 — Gérer ses animaux (Module A — REST + XML)
| Élément | Description |
| :--- | :--- |
| **Acteur** | Propriétaire (`OWNER`) |
| **Préconditions** | Utilisateur authentifié avec le rôle `OWNER`. |
| **Scénario nominal** | 1. L'interface charge les espèces et races depuis `/api/catalog` (XPath sur XML validé XSD).<br>2. Le propriétaire crée un animal (nom, espèce, race, date de naissance, sexe, poids).<br>3. Le service valide le couple `(speciesCode, breedCode)` via XPath, crée l'animal et initialise automatiquement son `MedicalRecord` dans une même transaction JDBC.<br>4. Il peut consulter, modifier ou archiver/supprimer ses animaux. |
| **Exceptions / Validations** | Couple espèce/race inexistant dans le XML ou poids `<= 0` (`400 Bad Request`) ; accès à un animal d'un autre propriétaire (`403 Forbidden`) ; suppression refusée si rendez-vous `ACCEPTED` ou annonce d'adoption `AVAILABLE` en cours (`409 Conflict`). |

### CU-04 & CU-05 — Dossier médical, vaccinations et traitements (Module A — REST + XML)
| Élément | Description |
| :--- | :--- |
| **Acteurs** | Vétérinaire (lecture + écriture), Propriétaire (lecture seule de ses animaux) |
| **Préconditions** | Acteur authentifié ; le vétérinaire doit avoir pris en charge l'animal (rendez-vous associé ou consultation clinique). |
| **Scénario nominal** | 1. L'acteur consulte le dossier médical, l'historique des vaccinations/traitements et les protocoles vaccinaux recommandés issus du XML via XPath.<br>2. Le vétérinaire met à jour les allergies/antécédents/groupe sanguin, enregistre une vaccination (`vaccineCode`, date, rappel, lot) ou un traitement (`diagnosis`, `medication`, `dosage`, notes).<br>3. Si le traitement est rattaché à un rendez-vous `ACCEPTED`, ce dernier passe à `COMPLETED`. |
| **Exceptions / Validations** | Tentative d'écriture par un `OWNER` (`403 Forbidden`) ; date de rappel `<=` date d'administration (`400 Bad Request`) ; code vaccin inconnu du XML (`400 Bad Request`). |

### CU-06 & CU-07 — Workflow des rendez-vous vétérinaires (Module A — SOAP)
| Élément | Description |
| :--- | :--- |
| **Acteurs** | Propriétaire (demande, consultation, annulation), Vétérinaire (consultation, acceptation, refus, annulation) |
| **Préconditions** | Acteur authentifié ; animal actif appartenant au propriétaire ; vétérinaire actif et disponible. |
| **Scénario nominal** | 1. Le propriétaire appelle `requestAppointment` → création au statut `PENDING`.<br>2. Le vétérinaire consulte ses demandes via `getVetAppointments` et appelle `acceptAppointment` (`ACCEPTED`) ou `rejectAppointment` (`REJECTED` avec motif).<br>3. Le propriétaire ou le vétérinaire peut appeler `cancelAppointment` (`CANCELLED`) selon les règles métier. |
| **Exceptions / Validations** | Date passée, créneau déjà occupé par un RDV `ACCEPTED` pour le vétérinaire, refus sans motif, ou annulation propriétaire à `< 24h` de l'échéance → `SOAPFault` métier explicite. |

### CU-08 & CU-09 — Consulter, publier et gérer une annonce d'adoption (Module B — REST + XML)
| Élément | Description |
| :--- | :--- |
| **Acteurs** | Visiteur (CU-08), Propriétaire (CU-08, CU-09) |
| **Préconditions** | CU-09 : utilisateur authentifié ; si `animalId` est fourni, l'animal lui appartient, est actif et n'a pas de RDV `ACCEPTED` futur ni d'autre annonce `AVAILABLE`. |
| **Scénario nominal** | 1. Le propriétaire crée une annonce (avec photo JPG/PNG et espèce/race validées par XML) → `adoption_status = AVAILABLE`, `moderation_status = PENDING_REVIEW`.<br>2. Une fois approuvée par l'Admin (`APPROVED`), l'annonce apparaît dans la recherche publique (`GET /api/adoptions`).<br>3. L'auteur peut la modifier (repasse en `PENDING_REVIEW`) ou la clôturer (`CANCELLED`). |
| **Exceptions / Validations** | Fichier non image ou `> 5 Mo` (`400 Bad Request`) ; tentative de réouverture d'une annonce déjà `ADOPTED` (`409 Conflict`). |

### CU-10 & CU-11 — Demander une adoption et traiter les demandes (Module B — REST)
| Élément | Description |
| :--- | :--- |
| **Acteur** | Propriétaire (`OWNER` demandeur et `OWNER` annonceur) |
| **Préconditions** | Annonce au statut `AVAILABLE` et `moderation_status = APPROVED`. |
| **Scénario nominal** | 1. Un utilisateur authentifié (autre que l'annonceur) envoie une demande motivée (`POST /api/adoptions/{id}/requests`) → `PENDING`.<br>2. L'annonceur consulte les demandes reçues et choisit `accept` ou `reject`.<br>3. En cas d'acceptation (transaction JDBC) : la demande passe à `ACCEPTED`, les autres demandes `PENDING` de l'annonce passent à `REJECTED`, l'annonce passe à `ADOPTED`, et la propriété de l'animal est transférée au demandeur (ou la fiche animal est créée s'il n'était pas encore enregistré). |
| **Exceptions / Validations** | Demande sur sa propre annonce (`400 Bad Request`) ; double demande `PENDING` du même utilisateur sur la même annonce (`409 Conflict`) ; action sur une annonce non `AVAILABLE` (`409 Conflict`). |

### CU-12, CU-13 & CU-14 — Animaux perdus et retrouvés (Module C — REST + XML)
| Élément | Description |
| :--- | :--- |
| **Acteurs** | Visiteur (CU-12), Propriétaire/Utilisateur (CU-12, CU-13, CU-14) |
| **Préconditions** | CU-13/CU-14 : utilisateur authentifié. |
| **Scénario nominal** | 1. L'utilisateur déclare un animal `LOST` ou `FOUND` avec photo, description, date, localisation, espèce/race (validées XML) et contact → statut initial `LOST` ou `FOUND`, `moderation_status = PENDING_REVIEW`.<br>2. Après approbation Admin (`APPROVED`), le signalement est consultable et filtrable publiquement.<br>3. L'auteur met à jour le statut vers `RECOVERED` puis `CLOSED` (`PATCH /api/lost-found/{id}/status`). |
| **Exceptions / Validations** | Date d'événement future (`400 Bad Request`) ; transition invalide (ex. `CLOSED` → `LOST`, `409 Conflict`) ; modification par un non-auteur (`403 Forbidden`). |

### CU-15, CU-16, CU-17 & CU-18 — Administration, modération et statistiques (Module D — REST)
| Élément | Description |
| :--- | :--- |
| **Acteur** | Administrateur (`ADMIN`) |
| **Préconditions** | Utilisateur authentifié avec le rôle `ADMIN`. |
| **Scénario nominal** | 1. Gérer les utilisateurs (lister, activer/désactiver).<br>2. Créer/modifier/désactiver un profil vétérinaire (transaction `users` + `veterinarian_profiles`).<br>3. Consulter la file `PENDING_REVIEW` (adoptions et signalements) et décider `APPROVE` ou `REJECT` (motif obligatoire).<br>4. Consulter les statistiques principales (`GET /api/admin/stats`). |
| **Exceptions / Validations** | Auto-désactivation de l'Admin connecté (`409 Conflict`) ; `REJECT` sans motif (`400 Bad Request`) ; numéro d'ordre vétérinaire ou email déjà pris (`409 Conflict`). |
