import pytest

from testpilot_research.provenance import Manifest, md5sum, verify


def test_manifest_round_trip(tmp_path):
    manifest = Manifest(
        source="demo", title="Demo", url="https://example.invalid", license="cc-by-4.0",
        citation="Demo 2026", notes=["first note"],
    )
    manifest.write(tmp_path)
    assert Manifest.read(tmp_path) == manifest


def test_verify_accepts_matching_and_rejects_wrong_checksum(tmp_path):
    file = tmp_path / "data.bin"
    file.write_bytes(b"testpilot")
    good = md5sum(file)
    assert verify(file, good).bytes == 9
    with pytest.raises(ValueError, match="does not match"):
        verify(file, "0" * 32)
