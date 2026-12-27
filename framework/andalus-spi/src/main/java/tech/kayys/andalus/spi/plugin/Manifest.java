package tech.kayys.andalus.spi.plugin;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import tech.kayys.andalus.core.Permission;
import tech.kayys.andalus.extension.Version;
import tech.kayys.andalus.resource.Resource;

/**
 * Manifest - describes a plugin or extension.
 *
 * <p>This is a first-class Resource in Andalus. Parsing and filesystem access
 * belong to an implementation or adapter, not this contract.</p>
 */
public interface Manifest extends Resource {

    ManifestId id();

    String name();

    Version version();

    /**
     * Andalus Plugin API compatibility version.
     */
    default Version apiVersion() {
        return Version.VERSION_1_0_0;
    }

    String description();

    String mainClass();

    List<Dependency> dependencies();

    List<ProvidedCapability> provides();

    List<RequiredCapability> requires();

    List<Permission> permissions();

    Map<String, Object> configuration();

    List<String> authors();

    String license();

    String repository();

    String documentation();

    tech.kayys.andalus.extension.Metadata metadata();

    ManifestStatus status();

    Path location();

    Manifest withStatus(ManifestStatus status);

    default boolean hasDependency(String id) {
        return dependencies().stream().anyMatch(dependency -> dependency.id().equals(id));
    }

    default Optional<Dependency> findDependency(String id) {
        return dependencies().stream().filter(dependency -> dependency.id().equals(id)).findFirst();
    }

    default boolean provides(String capability) {
        return provides().stream().anyMatch(provided -> provided.id().equals(capability));
    }

    default boolean requires(String capability) {
        return requires().stream().anyMatch(required -> required.id().equals(capability));
    }
}
