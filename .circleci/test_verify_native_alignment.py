import tempfile
import unittest
import warnings
from pathlib import Path
from zipfile import ZipFile

from verify_native_alignment import ELF_HEADER, PROGRAM_HEADER, check_apk, check_elf


def elf(align=16384, vaddr=0, machine=183, ptype=1):
    ident = b"\x7fELF\x02\x01\x01" + bytes(9)
    size = ELF_HEADER.size + PROGRAM_HEADER.size
    return (ELF_HEADER.pack(ident, 3, machine, 1, 0, ELF_HEADER.size, 0, 0,
                            ELF_HEADER.size, PROGRAM_HEADER.size, 1, 0, 0, 0)
            + PROGRAM_HEADER.pack(ptype, 5, 0, vaddr, 0, size, size, align))


class NativeAlignmentTest(unittest.TestCase):
    def test_compatible_segments(self):
        self.assertEqual(check_elf(elf()), 16384)
        self.assertEqual(check_elf(elf(65536)), 65536)

    def test_rejects_incompatible_or_malformed_segments(self):
        for data in (elf(4096), elf(24576), elf(vaddr=4096), elf(machine=62),
                     elf(ptype=2), elf()[:-1], b"not ELF"):
            with self.subTest(data=data):
                with self.assertRaises(ValueError):
                    check_elf(data)

    def test_checks_every_library_and_rejects_wrong_abi_or_duplicates(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "review.apk"
            with ZipFile(apk, "w") as archive:
                archive.writestr("lib/arm64-v8a/libfirst.so", elf())
                archive.writestr("lib/arm64-v8a/libsecond.so", elf(65536))
            self.assertEqual(len(check_apk(apk)), 2)
            for name, data in (("lib/arm64-v8a/libbad.so", elf(4096)),
                               ("lib/x86_64/libbad.so", elf()),
                               ("lib/arm64-v8a/libfirst.so", elf())):
                with self.subTest(name=name):
                    with warnings.catch_warnings():
                        warnings.simplefilter("ignore", UserWarning)
                        with ZipFile(apk, "w") as archive:
                            archive.writestr("lib/arm64-v8a/libfirst.so", elf())
                            archive.writestr(name, data)
                    with self.assertRaises(ValueError):
                        check_apk(apk)

    def test_rejects_empty_native_inventory(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "empty.apk"
            with ZipFile(apk, "w") as archive:
                archive.writestr("AndroidManifest.xml", b"fixture")
            with self.assertRaises(ValueError):
                check_apk(apk)


if __name__ == "__main__":
    unittest.main()
