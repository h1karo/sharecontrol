# Compatible release checks

ShareControl checks once each time the plugin starts. It uses the running Minecraft version, Paper build, Java feature version, installed plugin version and stable release channel. The check runs in the background and writes its outcome to the plugin log. World protection can start while the source is unavailable.

Run `/sc update check` to check again. The permission is `sharecontrol.command.update-check`, granted to operators by default. A denied sender receives one denial before the plugin looks up compatibility inputs or contacts the source. An authorized sender receives the result in their command context. An unknown Paper build prevents a lookup and produces a diagnostic. Build numbers from forks cannot identify an upstream Paper build.

Overlapping startup and manual checks for identical inputs share one request. A manual check after completion refreshes the result. Disabling the plugin cancels pending work. A player who disconnects before completion receives no delayed reply.

A check takes the installed ShareControl version, release channel, Minecraft version,
platform type and version, and Java feature version. Paper supplies its upstream
build number as the platform version. Published compatibility follows the server
checks for each JAR.

The release producer attaches `sharecontrol-release.json` and includes
`<!-- sharecontrol-release-schema: 1 -->` in the GitHub Release body.
The [sample manifest](../../updates/src/test/resources/ru/h1karo/sharecontrol/updates/manifest-1.2.3.json)
defines the version 1 field names. Its example digest covers the six UTF-8 bytes
of `sample`. A release can contain several JARs. Each artifact declares its own
filename, SHA-256, minimum Java feature and tested environments. Each environment
records a Minecraft version, a platform object and the exact JVM runtime.
For example, Paper build 273 is encoded as `"platform": {"type": "paper", "version": "273"}`.
A Fabric adapter would supply `fabric` and its loader version in the same fields.
The [synthetic mixed-platform release](../../updates/src/test/resources/ru/h1karo/sharecontrol/updates/manifest-mixed.json)
shows three JARs with their own compatibility records.

The selector checks the release channel and the JAR's minimum Java feature. Within
each tested environment it requires an exact match for Minecraft and platform type.
It then gives the running adapter the tested and running platform versions as
strings. Adapters use exact version matching by default and can supply their own
compatibility rule.

Paper compares positive upstream build numbers numerically. A JAR tested on Paper
26.3 build 273 is eligible on build 273 and later builds of Minecraft 26.3. Build 272
and Minecraft 26.4 fall outside that coverage. The manifest keeps the exact build
from the server run. A subsequent Paper build for the same Minecraft version can
therefore select the existing release.

The client can read releases that also contain environments for unfamiliar platforms.
If two files match, the check reports an ambiguous release. The publisher rejects
overlapping coverage before opening a draft.

The `javaRuntime` string uses the JDK `Runtime.Version` format, for example
`25.0.5.1+2-LTS`. The release tag equals the manifest version prefixed with `v`.
Each filename must be a distinct safe basename in the `ShareControl-*.jar` family.
Resolve it against the exact uploaded release asset. GitHub must report the manifest
and each declared file as `uploaded` with a positive byte size. JSON field names
must be unique within each object.
When GitHub supplies a SHA-256 digest, both sources must agree.

A check skips GitHub drafts, prereleases and historical releases that have
neither the manifest nor the marker. It inspects stable releases in descending
SemVer order. A valid incompatible release allows the search to continue. An
incomplete publication or unreadable source encountered before a match returns
a source failure, so an administrator can distinguish it from a completed
search that found no compatible build.

For a match newer than the installation, the result identifies the version,
filename and SHA-256 from the release. An equal or newer installation is current.
The check reads metadata only.
