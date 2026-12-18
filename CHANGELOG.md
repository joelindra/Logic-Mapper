# Changelog

[README](README.md) · [Migration guide](README.md#upgrade-from-v100) · [v1.0.0 source](https://github.com/joelindra/Logic-Mapper/tree/v1.0.0)

## v1.1.0 — 2026-12-18

This update adds project history, structured reviews and report exports to the original flow editor. The comparison starts at the [v1.0.0 tag](https://github.com/joelindra/Logic-Mapper/commit/63d05d5).

### v1.0.0 → v1.1.0

| Area | v1.0.0 | v1.1.0 |
| --- | --- | --- |
| Workspace | Canvas, toolbar and node details | Navigation sidebar, collapsible inspector, dashboard and global search |
| Map editing | Move nodes, add notes and connect steps | Multi-select, grid alignment, groups, locks, bookmarks, swimlanes, minimap and undo history |
| Review records | Notes attached to individual nodes | Explicit rules, review coverage, findings, linked records and dated follow-ups |
| Saved work | Manual JSON import and export | Encrypted `.lmap` projects, autosave, version comparison, snapshots and recovery |
| Sharing | JSON map | Report previews, HTML, PDF, DOCX, aggregate JSON and presentation mode |
| Build | Apache Ant, YAML configuration and legacy Burp API | Maven, Java 17, Montoya API and a packaged extension JAR |

### Added

- Search and commands through `Ctrl` / `Cmd` + `K`. Search results can open the corresponding step or inspector tab.
- Separate counts for completed reviews and resolved findings. The timeline combines review dates, evidence timestamps and edit history.
- Read-only originals, separate revisions, attachments, text comparison, image comparison and reviewer annotations.
- Four report templates with optional branding and section selection. Anonymous summaries contain aggregate counts only.
- A fictional document approval project, automated tests and reproducible UI previews.

### Changed

- The new inspector keeps the selected step visible while you read its notes, rules, evidence and findings.
- Automatic links are marked as assumptions. Manual positions survive a switch to swimlanes.
- Original outcomes remain visible alongside later reviews. A status change alone leaves the linked rule's outcome unchanged.
- The default project format is encrypted. Full JSON remains available as an explicit, unencrypted export.
- The build produces `target/Logic-Mapper-1.1.0.jar`. The extension log, Help dialog and JAR manifest identify the same release.

### Fixed during development

- Editing notes reuses cached project coverage and repaints only the affected step when its notes indicator changes.
- Canvas redraws use precomputed coverage labels for each step, including during zoom and drag operations.
- HTTP evidence and retest previews use Burp's native read-only editors. Attachment previews retain their image and text views.
- Repeated saves of unchanged content preserve earlier automatic backups.
- Imports and manual edits reject impossible calendar dates and follow-ups that precede the initial review.
- Adding a note clears the previous multi-selection and reopens a hidden inspector.
- Notes placed near the canvas boundary stay within the supported coordinates and can be saved.
- The zoom indicator follows the controls and displays fractional values below 1%.
- Version comparison shows both values when the automatic backup limit changes.

### Compatibility

Keep your original v1.0.0 JSON export. Use **Project → Import v1 JSON** and save the migrated map as a new `.lmap` file. The legacy exporter stored separate fields and omitted response data. An import can only reconstruct what the file contains.

The application release is **v1.1.0**. Full project files use schema 3. The loader also accepts schema 2. The original v1.0.0 application cannot open these newer project files.

## v1.0.0

The original tagged version provided a visual canvas, editable node labels and notes, manual connections, and JSON map import and export.
