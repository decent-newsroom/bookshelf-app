# ADR 0109 — EPUB import tutorial

The [Import EPUBs lesson](../tutorials/import-epubs.md) uses the offline catalog and shared viewer. It explains file selection, download links and the Gutenberg edition choice from [ADR 0106](0106-gutenberg-source-lookup.md). This keeps the form short and makes help available at the point of choice.

Settings lists the lesson alongside the other tutorials. My Books opens it from the form and edition chooser. Back and Close restore the originating sheet. The final Open My Books action leaves the import flow. The draft link uses existing saveable state. Edition results stay in memory and return to the draft after activity recreation.

The three illustrations use a sample local book, a read-only link field and a fictional publisher card. Opening the lesson never triggers a lookup, a download or a save.
