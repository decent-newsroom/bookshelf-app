# ADR 0089: Audiobook opening timestamps

Status: Accepted; owner-run build and device checks pending.

Store the latest successful audiobook player opening by book coordinate in the existing device-local reader preferences, separately from playback checkpoints and text reading progress. Record a timestamp for newly loaded players and reopening the active player. My Books combines these timestamps with existing text reader activity for Last opened sorting, placing unknown values last. Existing audiobook openings cannot be reconstructed, so they remain unknown until the next opening.

This metadata does not change resume positions, reading completion, cache clearing, or relay publication. It follows the existing reader preferences backup and device-transfer rules.
