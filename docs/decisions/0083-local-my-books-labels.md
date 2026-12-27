# ADR 0083: Local My Books labels and view options

Status: Accepted for local behavior; publication extended by [ADR 0085](0085-personal-label-publication.md).

My Books projects saved membership with search, sorting, author and personal-label filters, read visibility, and optional label grouping. View options are device-wide preferences and survive navigation and cache clearing. Unknown progress and recency sort after known values. Completion uses the existing reading presentation rather than a new independent read flag.

Personal labels are a many-to-many association between a book coordinate and user-entered names. The durable `personal-labels-v1.json` store partitions assignments by guest or signed-in public key, commits before updating observable state, and refuses writes if existing data is unreadable. Signing in does not migrate guest labels. Labels are independent of saved membership and cache clearing. They are distinct from publisher metadata and completion labels.

Label publication is specified separately in [ADR 0085](0085-personal-label-publication.md).

Owner-run build and device checks remain pending.
