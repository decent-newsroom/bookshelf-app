# ADR 0080: Collapsible reader Contents

- Status: Accepted
- Date: 2026-12-25
- Extends: 0061

## Context

Publications can have many nested indexes and hundreds of leaf events per division. Showing every entry in Contents makes navigation cumbersome.

## Decision

Show a collapsible hierarchy in the Contents sheet. Divisions start collapsed, and the active entry's ancestor divisions expand when the sheet opens. Disclosure controls are separate from heading navigation, with accessible expand and collapse labels. Expansion uses occurrence keys and lasts for the reader session; repeated references can be expanded independently. The displayed chapter count uses the complete known outline, not only visible rows.

Filter only the Contents projection. Keep the reader's canonical outline and row indices unchanged so progress, resume, search and highlight jumps retain their existing behavior. Unresolved division diagnostics remain visible.

## Consequences

Large outlines are easier to browse without changing chapter loading or offline storage. Owner-run build, tests and device verification remain necessary.
