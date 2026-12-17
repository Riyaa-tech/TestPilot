"""Provenance: where every dataset came from, so results can be traced and reproduced.

Each processed source folder gets a ``manifest.json`` like::

    {
      "source": "rtptorrent",
      "title": "RTPTorrent: An Open-source Dataset for Evaluating Regression Test Prioritization",
      "url": "https://zenodo.org/records/3610999",
      "license": "cc-by-4.0",
      "citation": "Mattis et al., MSR 2020, doi:10.1145/3379597.3387458",
      "files": [{"name": "package.zip", "md5": "977d...", "bytes": 4206900000}],
      "retrieved_at": "2026-12-17T16:00:00+00:00",
      "pipeline_version": "0.1.0",
      "notes": ["..."]
    }
"""

from __future__ import annotations

import hashlib
import json
from dataclasses import asdict, dataclass, field
from datetime import UTC, datetime
from pathlib import Path

from testpilot_research import __version__


@dataclass
class SourceFile:
    name: str
    md5: str
    bytes: int


@dataclass
class Manifest:
    source: str
    title: str
    url: str
    license: str
    citation: str
    files: list[SourceFile] = field(default_factory=list)
    retrieved_at: str = field(
        default_factory=lambda: datetime.now(UTC).isoformat(timespec="seconds")
    )
    pipeline_version: str = __version__
    notes: list[str] = field(default_factory=list)

    def write(self, folder: Path) -> Path:
        folder.mkdir(parents=True, exist_ok=True)
        path = folder / "manifest.json"
        path.write_text(json.dumps(asdict(self), indent=2) + "\n", encoding="utf-8")
        return path

    @staticmethod
    def read(folder: Path) -> Manifest:
        data = json.loads((folder / "manifest.json").read_text(encoding="utf-8"))
        data["files"] = [SourceFile(**f) for f in data.get("files", [])]
        return Manifest(**data)


def md5sum(path: Path, chunk_size: int = 1 << 20) -> str:
    digest = hashlib.md5(usedforsecurity=False)
    with path.open("rb") as handle:
        while chunk := handle.read(chunk_size):
            digest.update(chunk)
    return digest.hexdigest()


def verify(path: Path, expected_md5: str) -> SourceFile:
    """Checks a downloaded file against its published checksum; raises if it differs."""
    actual = md5sum(path)
    if actual != expected_md5:
        raise ValueError(f"{path.name}: md5 {actual} does not match published {expected_md5}")
    return SourceFile(name=path.name, md5=actual, bytes=path.stat().st_size)
