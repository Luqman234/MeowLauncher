# Roadmap

| Stage | Scope |
| --- | --- |
| 0 — Foundation | Reproducible Android project, runtime ADR, typed versioned configuration, threat model, and verification. |
| 1 — Programmable home | Native HOME role, searchable drawer, Lua-driven anchored layout and theme, clock, battery, dock, gestures, SAF bundle handling, reload, rollback, and recovery. |
| 2 — Layout | Freeform and relative positioning, grid layouts, explicit stacking, responsive sizing rules, workspaces, and workspace transitions. |
| 3 — Gestures and animation | Gesture arbitration, multi-touch, long presses, pinch, easing curves, springs, and component transitions. |
| 4 — Widgets and events | AppWidgetHost, permission-gated media and notifications, reusable shapes/text/images, and potentially isolated, budgeted Lua event handlers. |
| 5 — Dotfile tooling | Editor and validation commands, theme management, API introspection, diagnostics and profiling, and a narrowly scoped Termux interface. |

Keep API v1 compatibility tests. Add features only when Android exposes an appropriate integration and when configuration validation, lifecycle behavior, and recovery are covered.
