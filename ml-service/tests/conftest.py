import os
from pathlib import Path

# Tests load the real live-candidate model from the repository (read-only).
MODEL_DIR = Path(__file__).resolve().parents[2] / "research" / "models" / "p-tcpci-v1"
os.environ.setdefault("TESTPILOT_MODEL_DIR", str(MODEL_DIR))
