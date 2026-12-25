# Optional Integration Modules

## Purpose

The default Andalus Framework reactor should build the portable contracts and reusable capabilities without requiring snapshots from sibling products or external projects. Compatibility bridges that intentionally target another project's SPI remain available, but must not become prerequisites for the neutral Framework build.

## Wayang MCP compatibility bridge

- Module: `framework/andalus-mcp`
- Maven profile: `wayang-mcp-compat`
- External contract: `tech.kayys.wayang:agent-spi:1.0.0-SNAPSHOT`
- Role: map discovered MCP tools to Wayang `AgentSkill` and `SkillRegistry` contracts.
- It is not a portable Andalus skill contract and must not be depended on by default Framework modules.
- The unused `wayang-skill-spi` dependency was removed; retain only the external SPI actually referenced by source.

Build the adapter explicitly after installing the matching Wayang SPI artifact:

```bash
mvn -Pwayang-mcp-compat -pl framework/andalus-mcp -am test
```

## Policy for future integrations

1. Prefer a Framework-owned portable SPI when multiple consumers need the capability.
2. Put product-specific adapters in the product repository when the integration only serves that product.
3. If a compatibility bridge must remain here, isolate it behind an opt-in Maven profile.
4. Keep external snapshot repositories/artifacts out of default CI and default dependency graphs.
5. Document ownership, compatibility, external prerequisites, and how the adapter is tested.
