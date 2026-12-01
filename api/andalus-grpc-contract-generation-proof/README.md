# gRPC contract generation proof

This is an isolated build proof, not yet the published contract artifact. It compiles the existing schema from `../andalus-api-grpc/src/main/proto` using standalone protobuf tooling.

The proof deliberately does not inherit `andalus-parent`, join the production reactor, or depend on Quarkus/runtime modules. It reuses the existing schema so there is no second copy to drift.

## Version alignment

The standalone generator and runtime versions are pinned to the versions managed by the repository's current Quarkus platform:

| Component | Version | Source |
| --- | --- | --- |
| Quarkus platform | `4.0.1` | `quarkus.platform.version` in the Andalus root POM |
| Protobuf compiler/runtime | `4.35.1` | `protoc.version` / `protobuf-java.version` in Quarkus `quarkus-project` |
| gRPC compiler/runtime | `1.81.0` | `grpc.version` in Quarkus `quarkus-project` |

The versions are intentionally explicit here because this proof is standalone and does not import the Quarkus BOM. When the platform version changes, update this matrix from the corresponding Quarkus upstream release and rerun the proof. The versions do not establish that the Quarkus code-generation plugin and this standalone plugin produce byte-for-byte identical sources.

## Run locally

```bash
mvn -B -f api/andalus-grpc-contract-generation-proof/pom.xml clean verify
```

The build generates and compiles protobuf messages and gRPC Java stubs, then runs generated-contract smoke tests covering:

- protobuf package, Java package, and outer-class identity;
- the current eight service descriptor names;
- representative unary/server-streaming RPC shapes;
- representative protobuf field numbers.

The proof pins protobuf **4.35.1** and gRPC **1.81.0**, matching the versions managed by the Quarkus **4.0.1** platform BOM used by the production parent. This aligns the declared toolchain and generated-code dependencies, but does not by itself prove that the Quarkus build invokes identical generator options or that all production server implementations compile against a separately packaged contract artifact.

These tests are not a historical descriptor compatibility check. That requires a reviewed descriptor baseline and a breaking-change comparison.
A successful `verify` demonstrates independent generation and compilation of protobuf messages and gRPC Java stubs with the platform-aligned versions. It does not yet prove generated-class compatibility with the current Quarkus plugin output, production server compatibility, publication, client consumption, or wire compatibility against a historical release.



### Native executable classifier selection

The proof uses Maven's built-in operating-system profile activation to select the protoc and gRPC generator classifier. It deliberately avoids the `os-maven-plugin` build extension so Maven can read the project model without first resolving an additional extension artifact. Supported profiles currently cover Linux x86_64/aarch64, macOS x86_64/aarch64, and Windows x86_64.
