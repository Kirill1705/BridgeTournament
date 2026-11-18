# DDS Java/FFM

`dds-ffm-3.1.1.jar` contains the upstream Java bindings and the native DDS solver,
not a second JVM or an executable invoked through a shell. It is a local dependency
because upstream has not published these bindings to Maven Central.

- Source: https://github.com/dds-bridge/dds
- Revision: `5caf076eec200262583f642c01ea316ef48cbd24`
- Archive SHA-256: `022b98116e66133a395526c23d78623b3d7d769c4883d1d68595380758b38d7c`
- Jar SHA-256: `9d18fb36cd438374fe732eff4e1fee5efaf6b8abe0fd1e36027cea72485b28d9`
- Bundled native target: Linux x86-64, glibc 2.38 or later; Java classes target JDK 22+.
- License: Apache 2.0, included here and inside the jar as `META-INF/DDS-LICENSE.txt`.

Rebuild with `python3 scripts/build-dds.py`. Required tools: Python 3.12+, curl,
g++, and JDK 22+. The script checks the source archive checksum, compiles the
unmodified upstream C++ and Java bindings, and embeds only the solver, bindings,
license and revision. Downloaded sources and intermediate files stay in ignored
`build/dds/`. To replace the bundled platform, rebuild on that Linux architecture;
for other operating systems use the upstream Bazel recipe.

The JVM option is `--enable-native-access=ALL-UNNAMED`. Gradle `bootRun`, tests,
and both Docker images already set it. An explicit shared library can be
selected with `DDS_LIBRARY_PATH`; otherwise the jar's embedded library is used.
The embedded loader needs an executable temporary filesystem. If `/tmp` is
mounted with `noexec`, select a library outside it with `DDS_LIBRARY_PATH`, or
configure a dedicated executable extraction directory using `-Ddds.extract.dir=...`.

`DDS_TT_KIND=small DDS_TT_DEFAULT_MB=8 DDS_TT_LIMIT_MB=32` limits the search cache;
these are the defaults for `bootRun` and local Compose, not a cap on all native
memory. A context is freed after each calculation. The library is loaded lazily
once per solver instance.

VPS Compose uses an 80 MiB Java heap, a 32 MB DDS cache limit, and two malloc
arenas. Its image extracts DDS at build time into `/app/dds/libdds.so` and sets
`DDS_LIBRARY_PATH`, so the root filesystem stays read-only and `/tmp` stays `noexec`.

The adapter uses one worker and a bounded queue. Its deadline includes queueing.
Timeout wins exactly once: directors are notified and late responses are discarded.
A timeout cannot forcibly interrupt native code inside the JVM; the worker remains
occupied until the native call returns. No additional workers are spawned to replace it.
