# gRPC contract generation proof

This is an isolated build proof, **not yet the published contract artifact**.

It compiles the current schema from:

`../andalus-api-grpc/src/main/proto`

using the standalone protobuf Maven plugin. The proof intentionally does not inherit `andalus-parent`, join its reactor, or depend on Quarkus or Andalus runtime modules. Keeping the schema in its current location avoids maintaining a second copy during this experiment.

## Run locally

From the repository root:

```bash
mvn -B -f api/andalus-grpc-contract-generation-proof/pom.xml clean verify
```

The build should generate protobuf message classes and gRPC Java stubs, then compile them into the proof JAR.

## What this proves

A successful `verify` demonstrates that the current schema can be generated and compiled with only protobuf/gRPC Java runtime dependencies, independently of Quarkus server wiring.

It does **not** yet prove:

- compatibility with the generated classes currently emitted by the Quarkus plugin;
- compatibility with the exact gRPC/protobuf versions resolved by the production Quarkus BOM;
- compatibility of the production server implementation against this artifact;
- publication, downstream client consumption, or wire compatibility against a historical released baseline.

Those are explicit gates before moving schema ownership or adding a production contract module to the root reactor.

## Version policy

Generator/runtime versions are pinned in this proof POM so the experiment is reproducible. They are deliberately not inherited from Quarkus dependency management. Before promoting this into a published artifact, reconcile these versions with the supported Quarkus/runtime matrix and document the compatibility range.
