# Virtual Disk Format Specifications Implemented in `native/src/disk_image.cpp`

| Format | Spec Detail | Verified |
| --- | --- | --- |
| **RAW** (`.raw` / `.img`) | Sparse (`ftruncate`) or fixed zero-filled allocation; direct safe grow-only resize | Host C++ test PASS |
| **VHD Fixed** (`.vhd`) | Exact 512-byte Connectix footer (`conectix`), big-endian v1.0, disk type `2`, Microsoft CHS geometry, UUIDv4, ones-complement checksum | Host C++ test PASS |
| **QCOW2 v3** (`.qcow2`) | Big-endian `QFI\xfb` magic, version 3, 64 KiB clusters (`cluster_bits=16`), valid Refcount table (cluster 1), Refcount block (cluster 2), zeroed sparse L1 table (cluster 3+) | Host C++ test PASS |
| **VHDX** (`.vhdx`) | Header inspection (`vhdxfile` magic) | Inspect implemented |
