# OUI11C/HF03 visual acceptance (unpublished)

Local JVM checks validate opaque sRGB contrast calculations, alpha compositing, readable-color preservation and conflicting-surface normalization. They are not measurements of rendered Android pixels. The collection scope sets its own opaque surface; transparency is resolved on that surface, never assumed to blend against the underlying keyboard wallpaper. For a translucent root surface, a deterministic black or white backing is chosen from the root RGB luminance. The global keyboard scheme is not modified.

Use the exact candidate APK and synthetic collection entries. Test each of the sticker/sequence panels, both managers, sequence editor, import review, backup overview/review, sticker details/packs and native delivery diagnostic card in:

- light and dark theme; normal custom theme; adversarial low-contrast theme; translucent custom surface/container colors and conflicting light/dark roles;
- normal and 3x/4x font settings, portrait, landscape, split-screen and compact keyboard bounds;
- LTR and RTL locales, long translated labels and long user collection names;
- default, checked, unchecked, disabled, focused and pressed states, including native search text/hints/cursor and text selection.

Record actual theme inputs, observed screen/surface and control colors, device font scale, density and viewport. For synthetic data only, measure final composited text/background pairs (4.5:1), essential non-text outlines/control indicators versus adjacent colors (3:1), and ensure selected states remain understandable without color. Verify independent actions, accessible selected/disabled semantics, unchanged callback authorization and stable focus. Do not bypass FLAG_SECURE or export private screenshots; use an isolated synthetic visual harness for pixel sampling where the secure window prevents direct capture, and separately confirm real secure screen behavior with on-device observation. Keep measured results distinct from calculated colors. Report skipped, clipped or inaccessible paths as failures/pending, not as passes. Do not certify actual rendered contrast from the JVM suite.
