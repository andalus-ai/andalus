# gRPC contract generation proof

This is an isolated build proof, not yet the published contract artifact. It compiles the existing schema from `../andalus-api-grpc/src/main/proto` using standalone protobuf tooling.

The proof deliberately does not inherit `andalus-parent`, join the production reactor, or depend on Quarkus/runtime modules. It reuses the existing schema so there is no second copy to drift.

## Run locally

```bash
mvn -B -f api/andalus-grpc-contract-generation-proof/pom.xml clean verify
```

The build generates and compiles protobuf messages and gRPC Java stubs, then runs generated-contract smoke tests covering:

- protobuf package, Java package, and outer-class identity;
- the current eight service descriptor names;
- representative unary/server-streaming RPC shapes;
- representative protobuf field numbers.

The proof pins protobuf **4.33.2** and gRPC **1.79.0**, matching the versions managed by the Quarkus **3.32.2** platform BOM used by the production parent. This aligns the declared toolchain and generated-code dependencies, but does not by itself prove that the Quarkus build invokes identical generator options or that all production server implementations compile against a separately packaged contract artifact.

These tests are not a historical descriptor compatibility check. That requires a reviewed descriptor baseline and a breaking-change comparison.

