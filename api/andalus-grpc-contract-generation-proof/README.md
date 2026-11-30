# gRPC contract generation proof

This is an isolated build proof, not yet the published contract artifact. It compiles the existing schema from `../andalus-api-grpc/src/main/proto` using standalone protobuf tooling.

The proof deliberately does not inherit `andalus-parent`, join the production reactor, or depend on Quarkus/runtime modules. It reuses the existing schema so there is no second copy to drift.

## Version alignment

The standalone generator and runtime versions are pinned to the versions managed by the repository's current Quarkus platform:

| Component | Version | Source |
| --- | --- | --- |
| Quarkus platform | `3.32.2` | `quarkus.platform.version` in the Andalus root POM |
| Protobuf compiler/runtime | `4.33.2` | `protoc.version` / `protobuf-java.version` in Quarkus `quarkus-project` |
| gRPC compiler/runtime | `1.79.0` | `grpc.version` in Quarkus `quarkus-project` |

The versions are intentionally explicit here because this proof is standalone and does not import the Quarkus BOM. When the platform version changes, update this matrix from the corresponding Quarkus upstream release and rerun the proof. The versions do not establish that the Quarkus code-generation plugin and this standalone plugin produce byte-for-byte identical sources.

## Run locally

From the repository root:

```bash
mvn -B -f api/andalus-grpc-contract-generation-proof/pom.xml clean verify
```

A successful `verify` demonstrates independent generation and compilation of protobuf messages and gRPC Java stubs with the platform-aligned versions. It does not yet prove generated-class compatibility with the current Quarkus plugin output, production server compatibility, publication, client consumption, or wire compatibility against a historical release.

