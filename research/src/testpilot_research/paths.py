"""Where data lives on disk.

Raw downloads and generated tables are large and are never committed to Git. They go in
``$TP_DATA_DIR`` (default: ``research/data``, which is git-ignored).

Layout::

    data/
      raw/<source>/            downloaded archives, exactly as published
      interim/<source>/        unpacked or lightly converted files
      processed/<source>/      tables in the TestPilot schema (Parquet) + manifest.json
"""

import os
from pathlib import Path

_DEFAULT = Path(__file__).resolve().parents[2] / "data"


def data_dir() -> Path:
    return Path(os.environ.get("TP_DATA_DIR", _DEFAULT)).resolve()


def raw_dir(source: str) -> Path:
    return data_dir() / "raw" / source


def interim_dir(source: str) -> Path:
    return data_dir() / "interim" / source


def processed_dir(source: str) -> Path:
    return data_dir() / "processed" / source
