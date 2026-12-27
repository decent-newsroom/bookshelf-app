# ADR 0084: Discovery and relay hint preferences

Status: Accepted; extends ADRs 0082 and 0083.

Persist device-local switches for default Home shelves, community shelf discovery, and following relay hints. All default to on, preserving established behavior. Disabling community discovery cancels its work and clears its session state. New publication-index and chapter relay requests include externally supplied hints only when enabled; configured routes and HTTP services remain available. Community shelf resolution may use secure hints for unresolved publication coordinates when enabled. Switching the hint preference restarts community discovery and detail loading; other requests already in flight are not interrupted. Secure URL validation and existing relay limits still apply.

Owner build and device verification remain pending.
