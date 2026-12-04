# WPAForge 1.9.85

**Version code** 181 · **Released** 2026-12-05 · **Previous release** 1.9.70 (166) · **Covers** 1.9.79 → 1.9.85 (7 versions)

---

WPAForge's passphrase verdict system has been maintained continuously since early releases. This update makes no changes to it — the success/failure algorithm, the evidence-level definitions, and the attribution logic all remain as they were, and continue to be covered by the existing verdict test suite.

The work in this release sits outside the verdict system: organizing dictionaries from *files* into *assets*, giving each one a stable identity, an explicit lifecycle state, a single admission rule, and one consistent counting model; adding admission pre-checks and state-consistency protection to task execution; unifying the dialog system across the app; and strengthening data persistence and recovery.

All of it points at one thing: making the app give accurate, consistent, verifiable statements about the data and tasks it holds.

> **Scope**
> No changes were made to the passphrase verdict algorithm, success/failure criteria, or evidence-level definitions. No claims are made about improved hit rate, accuracy, or cracking speed. The stability of the existing verdict system is backed by zero changes to the relevant files within this range and by the existing test suite.

---

## At a glance

| Item | Value |
|---|---:|
| Versions covered | 7 (1.9.79 → 1.9.85) |
| Commits | 92 |
| Test classes | 252 → 280 |
| Assertions | 10,673 (all passing) |
| Verdict-chain files changed | **0** (22 files unchanged) |
| Bundled dictionaries | 13, contents unchanged |

---

## 1. Dictionary management and asset system

### 1.1 Asset identity

Every dictionary now has a stable identity that does not depend on its filename or the UI language. Identity is segmented by origin — bundled, user-imported, target-derived, generated, archived — each with its own anchor. User-imported dictionaries are identified by content hash: the same content is the same asset regardless of name or directory.

**What changes for you**: renaming, moving, or copying a dictionary no longer produces duplicate entries; the same dictionary reports the same identity on every screen.

### 1.2 Lifecycle states

Dictionary state expands from binary (present / absent) to five explicit states:

| State | Meaning |
|---|---|
| Enabled | Normal, usable |
| Template | Requires configuration before use |
| Quarantined | Kept for inspection, not executable |
| Archived | Disabled, moved to trash, restorable |
| User-disabled | Switched off by the user |

State is persisted and survives restarts.

**What changes for you**: you can disable a dictionary without deleting it; quarantined and archived entries stay visible with a stated reason, but never enter the execution path.

### 1.3 Asset center

A new page for viewing all data assets in one place, showing each dictionary's identity, origin, entry composition, current state, and the basis for that state.

Statistics are shown on two orthogonal axes, each labelled separately and never merged into one total:

- **Lifecycle** — enabled / quarantined / archived; mutually exclusive, summing to the asset count
- **Quality & provenance** — source clarity, quantified impurity; overlaps with the axis above

**What changes for you**: usable asset count and items needing attention can be read separately.

### 1.4 Unified admission check

Passphrase validity is now decided by a single implementation — 8 to 63 printable ASCII characters. Validation logic previously scattered across several stages now calls that one implementation, with a coverage test locking the constraint.

**What changes for you**: the valid-entry count reported at selection, loading, queueing, and execution is the same number, and it matches what actually runs.

### 1.5 Consistent counting

A dictionary's numbers are split into five independent definitions:

| Definition | Meaning |
|---|---|
| Raw records | Lines in the file |
| Expanded count | Theoretical count after rule expansion |
| Valid count | Entries passing the admission check |
| Invalid count | Entries failing the admission check |
| Duplicate count | Entries removed by de-duplication |

Wherever the UI shows "N entries", it means the valid count. Rule dictionaries no longer show configuration lines or theoretical brute-force volume — they show what they actually produce.

**What changes for you**: progress can reach 100%; on-screen numbers match what executes.

---

## 2. Dictionary quality and compatibility

### 2.1 Classified handling of unusable content

"Unusable" is now split into distinct categories, each with its own criterion and a readable reason:

- Intrinsically invalid content (e.g. non-ASCII characters)
- Incompatible with the current use
- Format does not meet requirements
- Asset state does not permit execution
- Kept but not currently executable

**What changes for you**: when a dictionary can't be used, the UI states which category applies instead of a generic message.

### 2.2 Bundled dictionary content review

Bundled dictionaries were checked for name-versus-content consistency, and mismatches were handled explicitly — archived, quarantined, or renamed. Each dictionary's composition and the reasoning for its disposition are documented.

The review is based on per-entry statistics. For example:

| Dictionary | Finding |
|---|---|
| Labelled "digits-only weak passwords" | 20 of 2,147 entries are digits; 1,358 are English dictionary words |
| Labelled "alphanumeric mix" | 10,440 of 13,255 entries are lowercase English dictionary words |

**What changes for you**: bundled dictionary names match their contents; disabled ones can be restored at any time.

### 2.3 Original asset protection

No disposition deletes the original file. Disabling moves to trash; quarantine keeps the file in place; renaming keeps the content. Processed views are separate from the original file.

**What changes for you**: every automated action is reversible; original data is never lost.

---

## 3. Dictionary generation and target derivation

### 3.1 Generator profiles

The built-in generator goes from one recipe to two:

| Profile | Output | Estimated time |
|---|---:|---|
| Lean (default) | 123 entries | ~12 min |
| Full | 336 entries | ~32 min |

Lean removes case-duplicate combinations, narrows the year range, and trims numeric suffixes; classic weak passphrases and numeric structure families are kept intact. The full recipe is unchanged — it also serves as the candidate-rebuild basis for resuming historical tasks, and its output sequence is what task progress is anchored to.

Times are estimated at the measured rate on this device (5.8 s/entry).

**What changes for you**: the lean profile is the default, so waiting time drops; the full profile remains available when full coverage is wanted.

### 3.2 Derivation input and result handling

- Derivation input fields now carry persistent labels that stay visible after typing
- Date input is strictly validated; ambiguous or invalid dates are rejected with a reason
- Empty results, write failures, and concurrency conflicts never replace the current valid dictionary
- Derived results are written atomically; interruption leaves no partial file

**What changes for you**: form fields stay identifiable; a failed derivation leaves your current dictionary untouched.

### 3.3 Storage and visibility of derived results

Derived output containing personal information is written to the app's private directory; the dictionary list now scans both public and private directories.

**What changes for you**: derived output stays out of public storage while remaining selectable.

---

## 4. Multi-dictionary tasks and execution

### 4.1 Admission pre-check on plan relay

Multi-dictionary plans now run an admission check at both task creation and relay to the next dictionary. Unusable entries are skipped with a recorded reason, and the plan advances to the next usable one; if none remain, the plan ends normally.

Pre-check results and "executed but skipped some candidates" are recorded as separate fields and shown separately in the UI.

**What changes for you**: when an entry in a plan becomes unusable, the UI shows why it was skipped, and the plan doesn't stall.

### 4.2 Final admission guard at execution

The admission check at execution time keeps its existing implementation, forming two layers with the new pre-check. The pre-check informs early; the final check confirms before running.

### 4.3 Task state, progress, and counting consistency

- "Position judged" and "position executed" are tracked as two separate cursors
- "Cumulative attempts" and "current round position" are kept distinct
- Skipped dictionaries do not count toward actual processed entries
- A residual running state after interruption is normalized to paused on next start

**What changes for you**: progress, counts, and state point to the same data in the UI and in the background.

---

## 5. Verdict system

### 5.1 No changes to verdict logic

Passphrase verdict is WPAForge's core technical capability, maintained continuously since early releases. This update makes no changes to it:

| Item | Status in this release |
|---|---|
| Success/failure algorithm | Unchanged |
| Evidence-level definitions (DIRECT / INFERRED / NONE) | Unchanged |
| Result attribution logic | Unchanged |
| Confidence assessment | Unchanged |
| Core verdict-chain implementation files | Zero changes in this range |

### 5.2 Existing verdict capabilities

The following were established in earlier releases and maintained since; they remain as they were:

- **Evidence sufficiency** — conclusions are graded by evidence level; insufficient evidence is never presented as a definitive result
- **Separated attribution** — authentication failure, authentication broadcast, and dumpsys output are attributed separately
- **Position independence** — results do not depend on a candidate's position in the dictionary
- **False-positive protection** — empty evidence never constitutes a success conclusion
- **Verdict lifecycle** — conclusions stay consistent across task state transitions

These are continuously covered by the existing verdict test suite, which was not modified in this update.

### 5.3 Boundary verification

Every verdict-chain file was checked individually: 22 files (11 core implementations + 11 verdict tests) show zero changes within this range. All changes land in four layers — dictionary management, task orchestration, UI presentation, and data persistence.

---

## 6. WPS module and environment checks

### 6.1 Page behaviour

Entering the WPS page now performs only a read-only environment check; scanning is user-initiated. The initial state reads "not scanned yet".

**What changes for you**: no forced wait when opening the page.

### 6.2 Environment check

Three layers are checked and reported separately:

| Layer | Check |
|---|---|
| Privilege | Is root available |
| Channel | Is the supplicant socket accessible |
| Session | Is the reply channel responsive |

WPS and the passphrase module use different execution channels, so their environment thresholds are evaluated separately.

**What changes for you**: when the environment is insufficient, the UI names the specific layer.

### 6.3 State and statistics display

Status card, statistics, and history presentation on the WPS page were restructured; the experimental-feature marker is clearly labelled; the clear action matches the passphrase page.

### 6.4 False-positive protection

Empty evidence never constitutes a hit; false-positive regression coverage spans 68 scenarios.

---

## 7. UI and interaction

### 7.1 Unified dialog system

Two dialog systems coexisted in the app — a custom dark rounded card and the platform default Material dialog. Both are now unified into one custom component, replacing 16 call sites.

Replacement is routed by interaction type:

| Interaction | Treatment |
|---|---|
| Informational | Unified info dialog |
| Irreversible action | Danger-coloured button conveys risk |
| Form input | Numeric keyboard and masking preserved |
| List selection | Card rows with icon and subtitle |

Two layout issues were fixed at the same time: dialog height now shrinks to content when short; button labels display in full in three-button layouts.

**What changes for you**: dialogs look consistent; password input is always masked; long content scrolls and short content doesn't fill the screen.

### 7.2 Target derivation and dictionary selection

Target selection changed from a plain text list to cards with icon and subtitle showing signal strength, security type, and channel. Unusable-dictionary notices, content viewing, and dictionary management dialogs all follow the same visual system.

### 7.3 Dictionary page

- Entry counts moved ahead of the name so truncation never hides the key number
- The asset-center entry changed from a full-width row to a three-way split button, raising the list start position
- The sort button is no longer pushed out of view in the English UI

### 7.4 Scrolling and navigation

Switching pages no longer carries over the previous page's scroll position; each page opens at the top.

### 7.5 Bilingual UI

Fixed several places where the English UI showed Chinese text or internal key names; added a UI text bilingual gate to constrain language completeness for future strings.

### 7.6 Settings page

The execution-channel description now states accurately that this is the only supported channel and what it requires.

---

## 8. Data safety and stability

### 8.1 Identity and lifecycle enforcement

Content fingerprinting now supplements filename matching. When a name doesn't match, the file's SHA-256 is checked against bundled dictionaries; a hit carries that dictionary's existing state. Renaming, copying, or moving to another directory no longer bypasses lifecycle constraints.

When content is modified the fingerprint no longer matches, and the file is treated as a user-owned asset — the content was changed by the user, so this determination reflects reality.

**What changes for you**: quarantined and archived states survive file operations.

### 8.2 Dictionary snapshot and recovery

Post-restart recovery now uses three tiers:

1. Is the path recorded in the snapshot still valid
2. If not, look for a same-content file in the dictionary directories by content fingerprint
3. If neither matches, mark as stale and state "no matching file found"

Name is not used as an identity basis; an empty name displays as "unnamed".

**What changes for you**: the current dictionary restores correctly after a restart.

### 8.3 Persistence

Dictionary writes, task-queue writes, and plan writes all use atomic writes (temp file → fsync → replace). Interruption leaves no partial file. Profile data is stored encrypted, with a defined plaintext migration path.

### 8.4 Trash and recovery

The trash mechanism previously handled cleanup of disabled bundled dictionaries. Its scope now extends to user dictionary derivation cleanup and quarantine handling — disabling, archiving, and quarantine all route to trash, viewable and restorable, with no direct-delete path remaining.

---

## 9. Testing and engineering

The test suite expanded alongside this work. The figures below indicate coverage scope and are not a product-reliability metric:

| Item | Value |
|---|---:|
| Test classes | 252 → 280 |
| Assertions | 10,673, all passing |

New coverage: dictionary identity (30), plan pre-check (27), snapshot recovery (25), generator profiles (11), admission-check consistency (353), task-lifecycle offline simulation (57).

Engineering tooling:

- The build gate now probes for the Android SDK path in multiple locations and reports clearly when the SDK is missing
- A dictionary manifest generator writes each bundled dictionary's hash, entry count, state, and shape distribution into a machine-readable file shipped with the package
- A release version consistency check constrains version numbers in pages and docs

These are engineering measures, not user-facing features.

---

## Compatibility and upgrade notes

| Item | Note |
|---|---|
| Upgrade | In-place install; no uninstall needed. Signing certificate unchanged |
| System requirement | Android 11 or later (API 30) |
| Permission | Root required |
| Dictionary directory | Existing files unaffected; on first visit to dictionary management, archived dictionaries move to trash (content unchanged, restorable) |
| Generator default | Default output changes from 336 to 123 entries; previously created tasks rebuild with their original profile and keep their progress |
| Dialog behaviour | Password inputs are uniformly masked |

---

<div align="center">

**WPAForge 1.9.85 (181)**

For use on networks you own or are authorised to test

</div>
