# OUI08 — embedded sequence panel

The existing emoji action retains its private search input and captured editor identity. The embedded panel now uses an adaptive lazy grid, selected filter chips, bounded cards, explicit management buttons and a separate confirmation for clearing recents. Its entire vertical surface scrolls when the keyboard window is short. Search results retain exact text and library order; previews alone are shortened. Favorite, recent and mixed-collection filters follow the existing library rules.

Tap inserts the complete sequence using the existing guarded route. Long press and overflow open management only. Search editing disables insertion and management. Every mutation rechecks the captured editor; no recents are recorded when personalization is disallowed. A screen-off or invalidated target clears panel and host search state and closes the action. New strings use the Android default locale fallback pending OUI11 translation.

Behavior tests: `SequencePanelChecks` is registered as hosted JUnit tests and has a standalone JVM main. `python3 -m unittest discover -s futox/tests -p test_sequence_panel_ui.py` verifies UI wiring. Compose compilation, lint, screen-reader and physical IME-window testing require the complete Android checkout and are not implied by these checks.
