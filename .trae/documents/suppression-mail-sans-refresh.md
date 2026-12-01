# Suppression d'un mail sans aucun refresh du widget

## Summary

Aujourd'hui, chaque suppression d'un mail (que ce soit via le bouton de la ligne du widget **ou** via l'aperçu) provoque un rechargement visible du widget : clignotement et remise en haut de la liste.

Objectif : rendre la suppression **totalement silencieuse** — seule la ligne supprimée disparaît, les autres lignes restent strictement en place, sans clignotement ni rechargement.

Pour cela, on abandonne la **liste défilante (collection `ListView`)** — la seule API framework pour signaler un changement de collection, `notifyAppWidgetViewDataChanged()`, force un `onDataSetChanged()` complet donc un reload total — au profit de **lignes fixes** mises à jour individuellement via `AppWidgetManager.partiallyUpdateAppWidget()`.

Contrepartie assumée et validée par l'utilisateur : **plus de défilement** au-delà de la hauteur du widget (les lignes fixes au-delà du nombre configuré sont simplement masquées).

Point secondaire (validé comme « secondaire ») : après suppression depuis l'aperçu, le launcher revient sur la page centrale du bureau au lieu de rester sur la page du widget.

---

## Current State Analysis

### Cause du refresh

- [EmailActionReceiver.kt](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/widget/EmailActionReceiver.kt#L128-L131) : en cas de succès, `executeMailAction()` appelle `EmailWidgetProvider.notifyListChanged(context, appWidgetId)`.
- [EmailWidgetProvider.kt](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/widget/EmailWidgetProvider.kt#L76-L88) : `notifyListChanged()` fait `AppWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_list)`.
- C'est la **seule** API pour signaler un changement de collection ; elle déclenche `EmailRemoteViewsFactory.onDataSetChanged()` → **rechargement complet** de la `ListView` (clignotement + retour en haut).
- Le chrome n'est pas reconstruit (pas d'`updateAppWidget` en cas de succès), donc il n'y a qu'**un seul** reload… mais il est total pour la liste.
- **Contrainte framework** : Android ne permet pas de retirer une seule ligne d'un widget à collection (ListView/GridView/StackView) sans recharger toute la liste. La seule échappatoire est d'abandonner le défilement et d'utiliser des lignes fixes + mise à jour partielle.

### Architecture actuelle (collection)

- Layout [widget_email.xml](file:///d:/Code/zemailwidget/app/src/main/res/layout/widget_email.xml) : `widget_list_container` (FrameLayout) contient `widget_list` (`ListView`) + `widget_empty` (`TextView`).
- [EmailWidgetProvider.updateAppWidget()](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/widget/EmailWidgetProvider.kt#L98-L199) : `setRemoteAdapter(R.id.widget_list, …)`, `setEmptyView`, `setPendingIntentTemplate(R.id.widget_list, …)` (clics via `setOnClickFillInIntent` par ligne).
- [EmailRemoteViewsService.kt](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/widget/EmailRemoteViewsService.kt) → [EmailRemoteViewsFactory.kt](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/widget/EmailRemoteViewsFactory.kt) : construit chaque ligne via [widget_email_item.xml](file:///d:/Code/zemailwidget/app/src/main/res/layout/widget_email_item.xml). Constantes `ACTION_SLOT_PREVIEW = -1`, `ACTION_SLOT_PRIMARY = 0`, `ACTION_SLOT_SECONDARY = 1`, `ACTION_SLOT_TERTIARY = 2`.
- Service déclaré dans [AndroidManifest.xml](file:///d:/Code/zemailwidget/app/src/main/AndroidManifest.xml#L59-L62).

### Autres points d'appel à corriger

- [ImapSyncWorker.kt](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/sync/ImapSyncWorker.kt#L56-L58) : chemin non-silencieux (refresh manuel) → `notifyListChanged`.
- [EmailPreviewActivity.kt](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/ui/preview/EmailPreviewActivity.kt#L111-L122) : `dismissToLauncher()` poste `notifyListChanged` 200 ms après `finish()`.
- [WidgetConfigActivity.kt](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/ui/config/WidgetConfigActivity.kt#L88-L93) : `onSave` appelle `refreshWidget` **puis** `notifyListChanged`.
- Validation config : `maxLines` borné `1..50` ([WidgetConfigActivity.kt L400](file:///d:/Code/zemailwidget/app/src/main/java/com/zemailwidget/ui/config/WidgetConfigActivity.kt#L400)).

### Hypothèse sur le point secondaire (aperçu)

Le retour à la page centrale est très probablement provoqué par le `notifyListChanged` (reload de collection) déclenché juste après le dismiss de l'aperçu : le reload de la collection fait re-focus/scroll le host launcher. En supprimant ce reload (remplacé par une mise à jour partielle), le symptôme devrait disparaître. Un plan de repli est prévu si ce n'est pas suffisant (voir § Secondaire).

---

## Proposed Changes

### 1. `app/src/main/res/layout/widget_email.xml` — remplacer la `ListView` par des lignes fixes

Remplacer le contenu de `widget_list_container` : supprimer la `ListView` `widget_list`, garder `widget_empty` (`TextView`), et ajouter un conteneur vertical `widget_rows` (`LinearLayout`) contenant **`MAX_ROWS = 10`** lignes pré-déclarées, avec des **IDs uniques** par ligne (obligatoire : `partiallyUpdateAppWidget` cible les vues par ID ; des IDs dupliqués renverraient toujours la première ligne).

Structure cible (avec `i` de `0` à `9`) :

```xml
<FrameLayout
    android:id="@+id/widget_list_container"
    android:layout_width="match_parent"
    android:layout_height="0dp"
    android:layout_weight="1">

    <LinearLayout
        android:id="@+id/widget_rows"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="vertical">

        <!-- Ligne i : item_row_i / item_text_i / item_subject_i / item_meta_i
             / item_primary_i / item_secondary_i / item_tertiary_i -->
    </LinearLayout>

    <TextView
        android:id="@+id/widget_empty"
        ... />
</FrameLayout>
```

Chaque ligne duplique la structure de l'ancien `widget_email_item.xml` mais avec l'ID suffixé par l'index : conteneur `item_row_i` (horizontal, `gravity=center_vertical`), bloc texte `item_text_i` (vertical) avec `item_subject_i` + `item_meta_i` (gone par défaut), puis 3 boutons `item_primary_i`, `item_secondary_i`, `item_tertiary_i` (TextView, `bg_action_button`, 36dp, gone par défaut). Le clic sur `item_row_i` servira d'aperçu (à la place des clics sur `item_text_block`/`item_subject`/`item_meta`).

Styles conservés : mêmes couleurs (`@color/widget_text`, `@color/widget_secondary_text`), mêmes tailles par défaut, `item_subject_i` en `maxLines=2` / `ellipsize=end`.

**IDs à créer (10 lignes × 7) :** `item_row_0..9`, `item_text_0..9`, `item_subject_0..9`, `item_meta_0..9`, `item_primary_0..9`, `item_secondary_0..9`, `item_tertiary_0..9`. Le reste de la racine (`widget_root`, `widget_header`, `widget_title`, `widget_refresh`, `widget_status`) reste inchangé.

### 2. `app/src/main/java/com/zemailwidget/widget/EmailWidgetProvider.kt` — binding des lignes + mise à jour partielle

- **Retirer** toute la mécanique de collection dans `updateAppWidget()` : `serviceIntent`, `setRemoteAdapter`, `setEmptyView`, `clickTemplate`, `setPendingIntentTemplate`. Cela supprime les imports `EmailRemoteViewsService`/`Uri`/`Intent` liés au template (garder ceux nécessaires au refresh/config).
- **Ajouter** des tableaux d'IDs de lignes dans le `companion object` :

```kotlin
const val MAX_ROWS = 10
private val ROW_IDS        = intArrayOf(R.id.item_row_0,  /* … */ R.id.item_row_9)
private val SUBJECT_IDS    = intArrayOf(R.id.item_subject_0, /* … */ R.id.item_subject_9)
private val META_IDS       = intArrayOf(R.id.item_meta_0, /* … */ R.id.item_meta_9)
private val PRIMARY_IDS    = intArrayOf(R.id.item_primary_0, /* … */ R.id.item_primary_9)
private val SECONDARY_IDS  = intArrayOf(R.id.item_secondary_0, /* … */ R.id.item_secondary_9)
private val TERTIARY_IDS   = intArrayOf(R.id.item_tertiary_0, /* … */ R.id.item_tertiary_9)
```

- **Ajouter** `bindRows(views: RemoteViews, config: WidgetConfig, emails: List<CachedEmail>)` :
  - `val rows = emails.take(minOf(config.maxLines.coerceAtLeast(1), MAX_ROWS))`.
  - Pour chaque `i` dans `0 until MAX_ROWS` :
    - si `i < rows.size` : `ROW_IDS[i]` VISIBLE ; texte + `setMaxLines(subjectMaxLines)` + tailles couleurs sur `SUBJECT_IDS[i]`/`META_IDS[i]` ; `META_IDS[i]` GONE si méta vide ; 3 boutons via `bindActionButton(...)` ; `setOnClickPendingIntent(ROW_IDS[i], previewPending)`.
    - sinon : `ROW_IDS[i]` GONE.
  - `widget_empty` VISIBLE si `rows.isEmpty()` sinon GONE.
- **Ajouter** `bindActionButton(views, viewId, action, pending)` (repris de la factory) et `labelFor(action)` + `buildMeta(email, config)` (repris de la factory, avec `dimColor` déjà présent).
- **Ajouter** des builders de `PendingIntent` (remplacent le template + fill-in) :
  - `rowPending(context, appWidgetId, index, slot, uid, folder)` → `PendingIntent.getBroadcast` vers `EmailActionReceiver` avec `action = ACTION_ITEM_CLICK`, extras `EXTRA_APP_WIDGET_ID`/`EXTRA_UID`/`EXTRA_FOLDER`/`EXTRA_ACTION_SLOT`, `data = Uri.parse("zemail://item/$appWidgetId/$index/$slot")`, `requestCode` unique, `FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE`.
  - `previewPending` = `rowPending(..., slot = ACTION_SLOT_PREVIEW, ...)`.
  - L'unicité par `data` (index + slot) garantit un `PendingIntent` distinct par bouton.
- **Ajouter** `refreshRows(context, appWidgetId)` : construit un `RemoteViews(packageName, R.layout.widget_email)` **ne contenant que** le binding des lignes + la visibilité de `widget_empty`, puis :

  ```kotlin
  appWidgetManager.partiallyUpdateAppWidget(appWidgetId, partialViews)
  ```
  Débounce conservé (250 ms) comme `notifyListChanged` aujourd'hui (renommer le mécanisme, mêmes `notifyHandler`/`pendingNotifies`).
- **Supprimer** `notifyListChanged()` (remplacée par `refreshRows`). `updateAppWidget()` (rebuild complet : config, erreur, premier affichage) appelle désormais `bindRows(...)` après avoir rendu `widget_list_container` VISIBLE et positionné `widget_empty`.
- `refreshWidget()` inchangé (rebuild chrome complet).

### 3. `app/src/main/java/com/zemailwidget/widget/EmailActionReceiver.kt` — déplacer les constantes d'action

- Les constantes `EXTRA_ACTION_SLOT`, `ACTION_SLOT_PREVIEW/PRIMARY/SECONDARY/TERTIARY` et `EXTRA_IS_SECONDARY` vivaient dans `EmailRemoteViewsFactory` (supprimée). Les **déplacer** dans le `companion object` d'`EmailActionReceiver` et mettre à jour les références.
- Mettre à jour la logique de `actionSlot` : lecture directe de `EXTRA_ACTION_SLOT` (défaut `ACTION_SLOT_PRIMARY`) ; retirer le repli `EXTRA_IS_SECONDARY` (plus d'anciens PendingIntent en circulation).
- `executeMailAction()` succès : remplacer `EmailWidgetProvider.notifyListChanged(...)` par `EmailWidgetProvider.refreshRows(context, appWidgetId)` (mise à jour partielle → la ligne disparaît, le reste ne bouge pas). Le chemin erreur reste `refreshWidget` (bandeau chrome).

### 4. `app/src/main/java/com/zemailwidget/sync/ImapSyncWorker.kt` — refresh manuel en partiel

- Chemin non-silencieux : remplacer `notifyListChanged` par `refreshRows` (mise à jour de la liste sans rebuild chrome → pas de clignotement lors d'un refresh manuel). Chemin silencieux et chemin erreur inchangés.

### 5. `app/src/main/java/com/zemailwidget/ui/preview/EmailPreviewActivity.kt` — refresh partiel au dismiss

- `dismissToLauncher()` : remplacer `EmailWidgetProvider.notifyListChanged(...)` par `EmailWidgetProvider.refreshRows(...)`. C'est aussi le **correctif principal** du point secondaire (suppression du reload de collection qui re-focus le launcher). On peut réduire le délai `postDelayed` (le partiel ne recharge pas la collection) mais le garder court (100–200 ms) reste sûr.

### 6. `app/src/main/java/com/zemailwidget/ui/config/WidgetConfigActivity.kt` — cohérence config

- `onSave` : supprimer l'appel `notifyListChanged` (le `refreshWidget` juste avant reconstruit déjà tout, lignes incluses).
- Validation `maxLines` : passer `parsedLines !in 1..50` → `parsedLines !in 1..MAX_ROWS` et message `"Mails affichés: 1 à 10"` (import ou référence à `EmailWidgetProvider.MAX_ROWS`). Le libellé reste « Nombre de mails affichés ».

### 7. `app/src/main/AndroidManifest.xml` — retirer le service de collection

- Supprimer le bloc `<service android:name=".widget.EmailRemoteViewsService" …/>` (lignes 59-62).

### 8. Fichiers supprimés (devenus morts)

- `app/src/main/java/com/zemailwidget/widget/EmailRemoteViewsService.kt`
- `app/src/main/java/com/zemailwidget/widget/EmailRemoteViewsFactory.kt`
- `app/src/main/res/layout/widget_email_item.xml` (structure inlinée dans `widget_email.xml`)

### Secondaire — retour page centrale depuis l'aperçu

1. **Correctif principal (inclus ci-dessus)** : ne plus appeler `notifyAppWidgetViewDataChanged` après le dismiss → plus de reload de collection → le launcher ne devrait plus se recentrer. À vérifier en premier.
2. **Repli si le symptôme persiste** : transformer l'aperçu en véritable fenêtre flottante (dialogue) pour ne pas masquer/recharger l'écran d'accueil :
   - `app/src/main/res/values/themes.xml` : dans `Theme.ZEmailWidget.PreviewDialog`, passer `android:windowIsFloating` à `true` (au lieu de `false`) — la fenêtre s'affiche par-dessus le launcher sans le mettre en arrière-plan, donc le launcher reste sur la page du widget à la fermeture.
   - Alternative complémentaire : retirer `android:noHistory="true"` / `android:taskAffinity=""` de l'activité `EmailPreviewActivity` dans le manifest si le recentrage subsiste.
   - Ce repli modifie l'apparence (overlay plein écran → dialogue flottant centré) : ne l'appliquer **que si** le point 1 ne suffit pas.

---

## Assumptions & Decisions

- **MAX_ROWS = 10** : nombre de lignes fixes pré-déclarées dans le layout. Choix pragmatique (hauteur réaliste d'un widget : ~7-8 lignes). Au-delà, les lignes sont masquées. `maxLines` est donc **borné à 1..10** côté config pour rester cohérent.
- **Plus de défilement** : conséquence directe et acceptée du passage aux lignes fixes.
- **Pas de `widget_email_item.xml` réutilisé via `<include>`** : `<include>` dupliquerait les IDs enfants, or `partiallyUpdateAppWidget` cible les vues par ID. Les lignes sont donc inlinées avec des IDs uniques (fichier XML plus volumineux, mais fonctionnellement requis).
- **`partiallyUpdateAppWidget` pour les changements de données** (suppression, refresh manuel, dismiss aperçu) ; **`updateAppWidget` uniquement** pour le chrome (config enregistrée, widget non configuré, bandeau d'erreur, premier affichage). C'est ce qui garantit l'absence de clignotement lors d'une suppression.
- Aucun nouveau fichier source créé ; uniquement des modifications + 3 suppressions.
- Le comportement « pas de message Chargement… » et le débounce 250 ms sont conservés à l'identique.

---

## Verification

1. **Compilation** (Windows) :
   `.\gradlew.bat :app:assembleDebug`
   → aucune erreur, aucun ID manquant (`item_row_*`, etc.).
2. **Suppression depuis le widget** : ajouter le widget, configurer (ex. 8 lignes), appuyer sur le bouton d'action d'une ligne.
   - Attendu : la ligne disparaît, **aucun clignotement**, les autres lignes restent à la même position, pas de retour en haut.
3. **Suppression depuis l'aperçu** : ouvrir l'aperçu d'un mail, supprimer.
   - Attendu : retour au launcher **sur la page du widget** (pas la page centrale) — ou, à défaut, vérifier si le symptôme persiste puis appliquer le repli du § Secondaire.
4. **Refresh manuel** (bouton actualiser) : la liste se met à jour **sans** clignotement du chrome.
5. **Erreur IMAP** (ex. identifiants erronés) : le bandeau d'erreur s'affiche (rebuild chrome légitime).
6. **Widget non configuré** : titre « Configurer le widget », conteneur liste masqué, ouverture de la config au tap.
7. **Widget vide** : `Aucun mail` visible, aucune ligne.
8. **Redimensionnement** : réduire la hauteur → les lignes en trop sont visuellement coupées (pas de scroll), sans crash.
