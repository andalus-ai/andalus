# Embedding compatibility baseline work item

## FND-022 — Establish a source and bytecode API baseline before embedding extraction

**Status:** Preliminary source declaration inventory added; bytecode baseline blocked on verified build/release artifact  
**Priority:** P0 — compatibility gate for optional adapter extraction

### Work in this phase

- Add a report-only scanner for public/protected declarations in `framework/andalus-embedding/src/main/java`.
- Emit JSON and Markdown reports for review.
- Add fixture tests for public types, methods, protected members and private-member exclusion.
- Add a `javap -protected -s` capture after the full Maven reactor build, with a SHA-256 manifest and failure-transparent output.
- Document the distinction between source declarations and compiled JVM ABI.
- Keep all production classes, service descriptors, dependencies, coordinates and versions unchanged.

### Remaining gates

- [ ] Obtain a successful CI execution and inspect the generated report, including implicit interface members that require manual review.
- [ ] Inspect the CI-captured bytecode report from a successful clean root reactor build with Java 25.
- [ ] Preserve and inspect the resulting JAR with `javap -public -s` or an equivalent bytecode tool.
- [ ] Verify whether a prior released JAR exists; use it as a compatibility baseline only after its origin and version are confirmed.
- [ ] Record constructors, methods, fields, nested types, generic signatures, annotations and service descriptors.
- [ ] Run clean consumer builds for Knowledge, RAG, Memory, Runtime Core and Wayang before and after extraction.

### Acceptance criteria

- The source inventory is reviewed and known false positives/limitations are documented.
- A compiled bytecode baseline exists and is reproducible.
- No public API or artifact boundary is changed until source and binary compatibility checks are available.
