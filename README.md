# ZEmail Widget

**Regarder un ou plusieurs dossiers mail comme des flux à trier.**

ZEmail est un widget Android qui affiche en direct le contenu d'un ou plusieurs dossiers IMAP sous forme de liste, directement sur l'écran d'accueil. Pas d'application à ouvrir, pas de boîte de réception complète à parcourir : on garde sous les yeux **un flux de mails à traiter**, et on le vide au fur et à mesure.

L'idée est simple : un dossier mail (ou plusieurs) devient un **flux d'entrée** que l'on trie comme une file d'attente. On lit l'objet, on survole le flux, et chaque ligne propose des boutons d'action pour **déplacer, archiver ou supprimer** le message en un tap.

## Fonctionnalités

- **Widget de collection** : la liste de mails est un vrai `RemoteViewsService`, elle défile et se met à jour sans reconstruire le widget.
- **Un ou plusieurs dossiers sources** : combinez `INBOX`, un dossier de veille, une boîte partagée… Les messages sont fusionnés et triés du plus récent au plus ancien.
- **Triage en un tap** : trois boutons par ligne, chacun configurable (`MOVE`, `ARCHIVE`, `DELETE` ou aucun).
- **Aperçu au tap** : un appui sur l'objet ouvre un aperçu du mail (expéditeur, date, extrait du corps).
- **Rafraîchissement manuel** : un bouton d'actualisation déclenche la synchro IMAP. Aucune synchro en arrière-plan, aucune consommation inutile de batterie.
- **Affichage personnalisable** : nombre de mails, taille de police, lignes du sujet, expéditeur/date/dossier affichés ou non, couleurs texte et fond.
- **Titre = dossiers** : l'en-tête rappelle les dossiers surveillés (ex. `INBOX · Veille`).
- **Économie d'encre** : rafraîchissement pensé pour les écrans **E-Ink** (voir plus bas), sans clignotement.

## Comment ça s'utilise

1. Ajoutez le widget **ZEmail** depuis le sélecteur de widgets de votre launcher.
2. À la première configuration (ou plus tard), renseignez votre compte IMAP :
   - **Serveur** et **port** (ex. `imap.exemple.com`, `993`),
   - **Sécurité** : `SSL` ou `STARTTLS`,
   - **Identifiant** et **mot de passe / mot de passe d'application**.
3. Cliquez sur **Lister les dossiers IMAP** pour récupérer la liste des dossiers du serveur.
4. Choisissez un ou plusieurs **dossiers sources**, puis les dossiers de destination **MOVE** et **ARCHIVE**.
5. Réglez l'affichage et les **trois actions**, puis **Enregistrer**.

Dans le widget :
- **Tap sur un mail** → aperçu.
- **Boutons encadrés** (à droite de la ligne) → action de triage immédiate.
- **Bouton d'actualisation** (pied du widget) → recharge le flux depuis le serveur.

## Actions de triage

| Action    | Effet sur le message                                  |
| --------- | ----------------------------------------------------- |
| `MOVE`    | Déplace vers le **dossier destination** configuré.     |
| `ARCHIVE` | Déplace vers le **dossier archive** configuré.         |
| `DELETE`  | Marque comme supprimé et purge le dossier source.      |
| `NONE`    | Bouton masqué.                                         |

Chaque bouton de ligne est indépendant : vous pouvez par exemple mettre `ARCHIVE`, `MOVE` et `DELETE`, ou seulement une action.

## Configuration IMAP

| Champ | Description |
| ----- | ----------- |
| Serveur / Port | Hôte IMAP et port (993 en SSL, 143 en STARTTLS). |
| Sécurité | `SSL` (implicite) ou `STARTTLS`. |
| Identifiant / Mot de passe | Identifiants du compte. Un **mot de passe d'application** est recommandé si votre fournisseur le propose. |
| Dossiers sources | Un ou plusieurs dossiers à surveiller. |
| Dossier destination (MOVE) | Cible de l'action `MOVE`. |
| Dossier archive (ARCHIVE) | Cible de l'action `ARCHIVE`. |
| Mails affichés | Nombre de lignes dans le widget (1 à 10). |
| Lignes du sujet | Hauteur maximale du sujet (1 à 6). |
| Taille police liste | 10 à 20 sp. |
| Couleur texte / fond | Format `AARRGGBB` (`00000000` = transparent). |

## Construire et installer

Prérequis : JDK 17 et le SDK Android (compileSdk 35).

```powershell
# Build de l'APK debug
.\build.ps1

# Build + installation sur le téléphone connecté en adb (adb install -r)
.\deploy.ps1
```

Ou directement via Gradle :

```bash
./gradlew assembleDebug
```

L'APK est généré dans `dist/`.

## Confidentialité

- Les identifiants IMAP sont stockés **localement et chiffrés** (`EncryptedSharedPreferences`).
- L'application ne dialogue **qu'avec votre serveur IMAP** : aucune donnée n'est envoyée à un tiers, aucun service externe.

## Technique

- **Kotlin**, UI de configuration en **Jetpack Compose**.
- **Widget de collection** : `AppWidgetProvider` + `RemoteViewsService` / `RemoteViewsFactory`.
- **IMAP** via JavaMail (`javax.mail`), dossiers lus en lecture seule, actions `MOVE` / `ARCHIVE` / `DELETE`.
- **minSdk 26**, **targetSdk 35**.

### Note : pas de clignotement sur E-Ink

Le widget est conçu pour ne **jamais reconstruire son « chrome »** (titre, pied) lors d'un rafraîchissement de données :

- Le rafraîchissement met à jour **uniquement la liste** via `notifyAppWidgetViewDataChanged`, sans ré-inflater le widget.
- La synchronisation IMAP tourne dans un simple thread (`goAsync()`), **pas via WorkManager** : WorkManager active/désactive son `RescheduleReceiver` à chaque tâche, ce qui émet un `ACTION_PACKAGE_CHANGED` → `ACTION_APPWIDGET_UPDATE` → reconstruction complète du widget et clignotement de l'écran. On l'évite en exécutant la synchro directement.

Résultat : sur un écran E-Ink, le titre reste figé et seule la ligne concernée change.
