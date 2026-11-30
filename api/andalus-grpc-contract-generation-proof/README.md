# gRPC contract generation proof

This is an isolated build proof, not yet the published contract artifact. It compiles the existing schema from `../andalus-api-grpc/src/main/proto` using standalone protobuf tooling.

The proof deliberately does not inherit `andalus-parent`, join the production reactor, or depend on Quarkus/runtime modules. It reuses the existing schema so there is no second copy to drift.

## Run locally

From the repository root:

```bash
mvn -B -f api/andalus-grpc-contract-generation-proof/pom.xml clean verify
```

A successful `verify` demonstrates independent generation and compilation of protobuf messages and gRPC Java stubs. It does not yet prove generated-class compatibility with Quarkus output, alignment with the Quarkus BOM, production server compatibility, publication, client consumption, or wire compatibility against a historical release.

Generator/runtime versions are pinned for reproducibility. They must be reconciled with the supported Quarkus/runtime matrix before promotion into a published contract artifact.
