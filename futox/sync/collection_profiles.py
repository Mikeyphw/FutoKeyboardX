"""Fixed HF21 compatibility profiles; no caller-defined test subsets."""
import os
from dataclasses import dataclass

from collection_instrumentation import EXPECTED


@dataclass(frozen=True)
class Profile:
    api: int
    width: int
    height: int
    density: int
    font: str
    rotation: int
    roster: tuple


FULL = tuple(sorted(EXPECTED))
PROFILES = {
    "api35": Profile(35, 1080, 2400, 420, "1.0", 0, FULL),
    "api36": Profile(36, 1080, 2400, 420, "1.0", 0, FULL),
    "compact-large": Profile(35, 720, 1280, 320, "1.5", 0, tuple(sorted((
        "collectionEditorSelectionAndDisabledSave", "collectionFilterSelectionSemantics",
        "sequenceCreateEntryPoints", "stickerDetailsReturnAndIndependentActions",
        "privateSearchLargeFontConfiguration", "privateSearchRtlDirectionAndQueryIntegrity",
    )))),
    "landscape": Profile(36, 1080, 2400, 420, "1.0", 1, tuple(sorted((
        "collectionEditorSelectionAndDisabledSave", "collectionFilterSelectionSemantics",
        "sequenceCreateEntryPoints", "stickerDetailsReturnAndIndependentActions",
        "privateSearchRtlDirectionAndQueryIntegrity", "sequenceDraftSurvivesLiveRotation",
        "privateSearchConfigurationAndScreenOff",
    )))),
}
EXTRA = ("api36", "compact-large", "landscape")


def selected():
    name = os.environ.get("FUTOX_COMPAT_PROFILE", "api35")
    if name not in PROFILES:
        raise ValueError("Unknown instrumentation compatibility profile")
    profile = PROFILES[name]
    if not profile.roster or len(set(profile.roster)) != len(profile.roster) or not set(profile.roster) <= EXPECTED:
        raise ValueError("Invalid profile roster")
    return name, profile


def settings():
    name, p = selected()
    return {"profile": name, "api": p.api, "width": p.width, "height": p.height,
            "density": p.density, "font": p.font, "rotation": p.rotation}


if __name__ == "__main__":
    name, p = selected()
    print(f"api={p.api}\nsize={p.width}x{p.height}\ndensity={p.density}\nfont={p.font}\nrotation={p.rotation}")
