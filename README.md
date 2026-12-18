# Logic Mapper v1.1.0

**A local workspace for documenting business processes in Burp Suite.** Map a workflow, record what each role should do, and keep the original decision alongside later reviews.

[Quick start](#quick-start) · [Upgrade from v1.0.0](#upgrade-from-v100) · [Canvas controls](#canvas-controls) · [Reports](#reports) · [Recovery](#recovery) · [Changelog](CHANGELOG.md)

![Fictional approval process with Employee, Manager and Auditor swimlanes. The inspector shows the two rules for the review step.](docs/images/document-approval.png)

*The built-in document approval demo shows three steps, five requirements and one resolved finding. The screenshot uses the standalone Swing test view. Appearance varies with the host theme.*

## Quick start

Build from the repository root with **JDK 17 or later** and **Maven**.

```sh
mvn clean package
```

1. In Burp Suite, open **Extensions → Installed → Add** and select **Java**.
2. Choose `target/Logic-Mapper-1.1.0.jar`. This file includes Gson and PDFBox. Burp supplies the Montoya API.
3. Open **Logic Mapper → Project → Open fictional demo**. You can explore the example without importing any data.

### Read the demo in three steps

| Open | What to look for |
| --- | --- |
| **Coverage** | Four of five applicable requirements have been reviewed. The fifth is still in progress. A reviewed requirement counts toward coverage even if it failed. |
| **Archive decision → Rules → BR-04** | The original document omitted the reviewer's role. The latest review records that the role now appears. |
| **Findings → F-01 → Retest & history** | Compare the initial and follow-up documents. The finding is fixed while the project still has one outstanding review. |

To start a separate project, choose **Project → New engagement**. Add a note, then select **Save** and choose a new `.lmap` file. The status bar confirms when autosave is active.

> [!IMPORTANT]
> Use a passphrase of at least 12 characters and keep it somewhere safe. The application cannot recover a forgotten passphrase. The original passphrase is also required to open backups.

## Upgrade from v1.0.0

1. Keep a copy of the original JSON export.
2. Choose **Project → Import v1 JSON**. Select **Open as separate project** to review it in isolation, or **Append to current** to add its steps to the open map.
3. Check the names, notes, positions and connections. The importer assigns new IDs and reconstructs legacy records from the fields in the file. The tagged v1.0.0 exporter did not store responses.
4. Save to a new `.lmap` file. Keep the JSON if you need to return to v1.0.0.

**Release numbers and file formats are independent.** Logic Mapper v1.1.0 writes project schema 3. Use **Project → Open v2 / v3 JSON** for full JSON files with either schema and **Open encrypted project** for `.lmap` files. Schema 2 imports receive stable rule IDs. Check **Findings → Edit → Linked rules** because migration leaves free-text references unlinked.

## Canvas controls

| Action | Control |
| --- | --- |
| Find a step, note, rule or command | `Ctrl` / `Cmd` + `K`. Enter several words and press `Enter` to open the first match. |
| Add or edit a step | **+ Note** opens the inspector. Double-click a step to edit its details. |
| Connect steps | `Ctrl` / `Cmd` + click the source, then click the destination. Press `Esc` to cancel. |
| Edit or remove a connection | Double-click a line to edit it. `Shift` + click removes it. Dashed lines indicate assumptions. |
| Select several steps | `Shift` + click, or drag a box from empty space. Use **Selection** to group, fold, lock, bookmark or snap to the grid. |
| Move around the map | Hold `Space` and drag, drag with the middle mouse button, or use the minimap. |
| Zoom and recenter | `Ctrl` / `Cmd` + mouse wheel, **+** or **−**. Click the percentage to reset to 100%. **Fit** shows the map and **Focus** centers the selected step. |
| Change layout | **Arrange** moves unlocked steps onto a grid. **Swimlanes** groups steps by role and preserves manual positions. |
| Undo changes | **Undo history** keeps up to 40 checkpoints in the current session. Switching projects clears them. |
| Remove an unlinked step | Press `Delete` or `Backspace` while the canvas has focus. |

Search includes labels, notes, metadata and review text. It excludes raw messages and attachment contents.

## Review records

- **Rules** store the expected behavior, what the reviewer observed and the outcome. Coverage excludes entries marked **N/A**. A dash means there are no applicable requirements.
- **Findings** can link to several steps. Each linked rule or evidence item must belong to one of those steps. The latest dated review determines the finding status. The last entry wins a same-day tie.
- **Retests** use `YYYY-MM-DD` and may occur on the initial review date or later. A rule's outcome changes only when the reviewer explicitly reassesses it. Conflicting same-day outcomes are flagged.
- **Evidence → View** opens HTTP records in Burp's read-only request and response editors. A response tab appears only when a response was recorded. The same editors appear in **Retest & history**. Attachments open as images or text.
- **Compare** highlights text changes and changed pixels in equal-sized images. **Annotate** stores comments separately. Mark a comment to include it in the report appendix.
- **Timeline** combines review dates, capture times and up to 1,000 edit events. History is editable. Record digests check consistency with stored content and do not establish independent proof of origin.

## Reports

Open **Reports**, choose a template and preview the content before exporting **HTML**, **PDF** or **DOCX**. The preview shows sections. Printed page breaks may differ.

| Template | Included content |
| --- | --- |
| **Anonymous summary** · default | Aggregate counts only. Also available from **Project → Export JSON**. |
| **Executive** | Overview, project details, organization, optional logo, summary and methodology. |
| **Internal review** | Executive content plus flow diagram, steps, requirements, findings, review history, evidence metadata and marked annotations. |
| **Custom** | Choose which of the four detailed sections to include. |

Reports omit raw messages, attachment contents, identity aliases and private step notes. Review other free text before sharing. **Present** hides names, notes, relationship labels and the inspector inside Logic Mapper. The graph, counts, severity and status can remain visible.

> [!WARNING]
> **Full private JSON** is an unencrypted copy of the project, including private notes, attachments and raw messages. An anonymous summary contains only counts and cannot restore a project.

## Recovery

| Situation | What to do |
| --- | --- |
| Save a checkpoint | Choose **Versions → Snapshot** and give it a name. Named snapshots and pre-restore copies are retained separately. |
| Revisit an older version | Choose **Compare with current**, then **Restore**. Logic Mapper saves a safety snapshot before restoring. |
| Recover after an interruption | Choose **Project → Recover backup** and select a complete copy from `<filename>.lmap.history`. Recovery opens it in memory. Save to a new path. |
| Autosave paused after an external change | Keep the editor open and use **Project → Save as encrypted project**. The application does not merge concurrent edits. |

Autosave starts after an encrypted file has been saved or opened. It waits about 1.6 seconds after edits. Check for **Saved** before closing. Unsaved projects and edits still waiting for autosave may be lost after an interruption.

The default is **five automatic backups**. Change it under **Versions → Set retention** to keep 1–30. Saving unchanged content preserves the existing backup history. Keep the history folder private alongside the project file.

<details>
<summary>File limits and compatibility</summary>

| Item | Limit or behavior |
| --- | --- |
| Project | 128 MiB including encoded content |
| Attachment | 8 MiB per file |
| Image preview | 16 megapixels |
| Text comparison | First 256 KiB of UTF-8 text with up to 32 lines of lookahead |
| Logo | 4 MiB and 16 megapixels |
| PDF fonts | Arial or DejaVu Sans with Helvetica fallback. Unsupported characters appear as question marks. Use HTML or DOCX if needed. |

Encrypted projects use AES-256-GCM with a fresh nonce per write. PBKDF2-HMAC-SHA256 uses a per-file salt and 600,000 iterations. The application checks for changes before replacing a file. Avoid simultaneous writers to the same path.

</details>

## Development

The build targets Java 17 and compiles against Montoya API `2026.2`. The tests use synthetic records and simulated host interfaces.

```sh
mvn test
mvn "-Djava.awt.headless=true" "-Dpreview=true" verify
```

The second command creates sample reports and UI previews in `target/`, including `demo-workspace.png`. The performance test uses 2,000 synthetic steps. Run the fictional demo in the host application to check theme, layout and keyboard behavior separately.

See [CHANGELOG.md](CHANGELOG.md) for the full v1.0.0 → v1.1.0 comparison.
