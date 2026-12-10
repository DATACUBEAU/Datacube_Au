"""Check ARM64 ELF LOAD alignment in an unsigned APK (ZIP alignment is separate)."""
import argparse
import struct
from pathlib import Path
from zipfile import ZipFile

PAGE = 16384
ELF_HEADER = struct.Struct("<16sHHIQQQIHHHHHH")
PROGRAM_HEADER = struct.Struct("<IIQQQQQQ")


def check_elf(data):
    if len(data) < ELF_HEADER.size:
        raise ValueError("truncated ELF header")
    ident, kind, machine, version, _, phoff, _, _, ehsize, phentsize, phnum, *_ = ELF_HEADER.unpack_from(data)
    if ident[:7] != b"\x7fELF\x02\x01\x01" or kind != 3 or machine != 183 or version != 1:
        raise ValueError("expected little-endian ARM64 ELF shared object")
    if ehsize != ELF_HEADER.size or phentsize != PROGRAM_HEADER.size or not 0 < phnum < 65535:
        raise ValueError("invalid ELF program-header layout")
    if phoff < ehsize or phoff + phnum * phentsize > len(data):
        raise ValueError("truncated ELF program headers")
    loads = []
    for index in range(phnum):
        ptype, _, offset, vaddr, _, filesz, memsz, align = PROGRAM_HEADER.unpack_from(
            data, phoff + index * phentsize
        )
        if ptype != 1:
            continue
        if filesz > memsz or offset + filesz > len(data):
            raise ValueError("invalid LOAD file range")
        if align < PAGE or align & (align - 1) or offset % align != vaddr % align:
            raise ValueError("LOAD segment is not 16 KiB compatible")
        loads.append(align)
    if not loads:
        raise ValueError("no LOAD segments")
    return min(loads)


def check_apk(path):
    evidence = {}
    with ZipFile(path) as archive:
        for item in archive.infolist():
            if not item.filename.startswith("lib/") or not item.filename.endswith(".so"):
                continue
            if len(item.filename.split("/")) != 3 or not item.filename.startswith("lib/arm64-v8a/"):
                raise ValueError("unexpected native library path: " + item.filename)
            if item.filename in evidence:
                raise ValueError("duplicate native library: " + item.filename)
            try:
                evidence[item.filename] = check_elf(archive.read(item))
            except ValueError as error:
                raise ValueError(f"{item.filename}: {error}") from error
    if not evidence:
        raise ValueError("APK contains no native libraries")
    return evidence


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    for name, alignment in sorted(check_apk(args.apk).items()):
        print(f"{name}: minimum LOAD alignment {alignment} bytes")
    print("ARM64 ELF LOAD alignment passed (16 KiB minimum).")


if __name__ == "__main__":
    main()
