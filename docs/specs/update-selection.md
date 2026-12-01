# Compatible release checks

A check takes the installed ShareControl version, platform, Minecraft version,
Paper build ID, Java feature version and release channel. The initial target is
Paper 26.3 build 265 with Java 25 or later on the stable channel.

The release producer attaches `sharecontrol-release.json` and includes
`<!-- sharecontrol-release-schema: 1 -->` in the GitHub Release body.
The [sample manifest](../../updates/src/test/resources/ru/h1karo/sharecontrol/updates/manifest-1.2.3.json)
defines the version 1 field names. Its example digest covers the five UTF-8 bytes
of `sample`. Each tested environment records one exact
Minecraft version, build ID and Java runtime. The `javaRuntime` string uses the JDK
`Runtime.Version` format, for example `25.0.5.1+2-LTS`. Selection compares the running
JVM with the artifact's separate `minimumJava` feature number. The release tag must equal
the manifest version prefixed with `v`. A Paper filename must be a basename in the
`ShareControl-Paper.jar` naming family, with an optional numeric version suffix such as
`26.3` and the `.jar` extension. Resolve the manifest filename against that exact uploaded
release asset and compare its optional digest. GitHub must report the manifest and each declared file
as `uploaded`
with a positive byte size. JSON field names must be unique within each object.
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
