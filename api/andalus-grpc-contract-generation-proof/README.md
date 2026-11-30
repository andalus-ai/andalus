# gRPC contract generation proof

This is an isolated build proof, not yet the published contract artifact. It compiles the existing schema from `../andalus-api-grpc/src/main/proto` using standalone protobuf tooling.

The proof deliberately does not inherit `andalus-parent`, join the production reactor, or depend on Quarkus/runtime modules. It reuses the existing schema so there is no second copy to drift.

## Run locally

From the repository root:

```bash
mvn -B -f api/andalus-grpc-contract-generation-proof/pom.xml clean verify
```

The build generates and compiles protobuf messages and gRPC Java stubs, then runs generated-contract smoke tests covering:

- protobuf package, Java package, and outer-class identity;
- the current eight service descriptor names;
- representative unary/server-streaming RPC shapes;
- representative protobuf field numbers.

These are source-compatibility guardrails for the generated artifact. They are **not** a historical descriptor compatibility test and do not prove that the current Quarkus-generated output or production server implementations use the same generator/runtime versions.

Generator/runtime versions are pinned for reproducibility. They must be reconciled with the supported Quarkus/runtime matrix before promotion into a published contract artifact.
