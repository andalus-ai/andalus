package tech.kayys.andalus.jakarta.agentic.deployment;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;

/**
 * Discovers Jakarta Agentic AI agents from the Quarkus combined index and
 * validates the structural rules needed before trigger dispatch is installed.
 *
 * <p>This class deliberately performs no reflective class loading. All
 * discovery is based on Jandex metadata during Quarkus augmentation.</p>
 */
final class AgentDefinitionValidator {

    private static final DotName AGENT = DotName.createSimple("jakarta.ai.agent.Agent");
    private static final DotName TRIGGER = DotName.createSimple("jakarta.ai.agent.Trigger");
    private static final DotName DECISION = DotName.createSimple("jakarta.ai.agent.Decision");
    private static final DotName ACTION = DotName.createSimple("jakarta.ai.agent.Action");
    private static final DotName OUTCOME = DotName.createSimple("jakarta.ai.agent.Outcome");
    private static final DotName ON_EXCEPTION = DotName.createSimple("jakarta.ai.agent.OnException");

    private static final List<DotName> PHASE_ANNOTATIONS =
            List.of(TRIGGER, DECISION, ACTION, OUTCOME, ON_EXCEPTION);
    private static final Set<DotName> PHASE_ANNOTATION_SET = Set.copyOf(PHASE_ANNOTATIONS);
    private static final DotName OBJECT = DotName.createSimple(Object.class.getName());

    private AgentDefinitionValidator() {
    }

    static List<AgentDescriptor> discover(IndexView index) {
        Map<String, ClassInfo> agents = new TreeMap<>();
        for (AnnotationInstance annotation : index.getAnnotations(AGENT)) {
            if (annotation.target().kind() != AnnotationTarget.Kind.CLASS) {
                continue;
            }
            ClassInfo agentClass = annotation.target().asClass();
            agents.put(agentClass.name().toString(), agentClass);
        }

        List<String> errors = new ArrayList<>();
        List<AgentDescriptor> descriptors = new ArrayList<>();
        for (ClassInfo agentClass : agents.values()) {
            if (agentClass.isInterface() || agentClass.isAbstract() || agentClass.isAnnotation()) {
                errors.add(agentClass.name() + ": @Agent must annotate a concrete class");
                continue;
            }

            List<MethodInfo> phaseMethods = effectivePhaseMethods(agentClass, index, errors);
            List<MethodInfo> triggers = methodsWith(phaseMethods, TRIGGER);
            List<MethodInfo> outcomes = methodsWith(phaseMethods, OUTCOME);

            if (triggers.size() != 1) {
                errors.add(agentClass.name() + ": expected exactly one effective @Trigger method, found "
                        + triggers.size());
            }
            if (outcomes.size() > 1) {
                errors.add(agentClass.name() + ": expected at most one effective @Outcome method, found "
                        + outcomes.size());
            }

            for (MethodInfo method : phaseMethods) {
                validateMethod(agentClass, method, errors);
            }

            if (triggers.size() == 1 && triggers.get(0).parametersCount() == 1) {
                MethodInfo trigger = triggers.get(0);
                descriptors.add(new AgentDescriptor(
                        agentClass.name().toString(),
                        trigger.name(),
                        trigger.parameterType(0).name().toString()));
            }
        }

        if (!errors.isEmpty()) {
            throw new IllegalStateException("Invalid Jakarta Agentic AI agent declarations:\n - "
                    + String.join("\n - ", errors));
        }
        return List.copyOf(descriptors);
    }

    private static List<MethodInfo> effectivePhaseMethods(
            ClassInfo agentClass,
            IndexView index,
            List<String> errors) {
        List<ClassInfo> hierarchy = new ArrayList<>();
        ClassInfo current = agentClass;
        while (current != null && !OBJECT.equals(current.name())) {
            hierarchy.add(current);
            DotName parentName = current.superName();
            current = parentName == null ? null : index.getClassByName(parentName);
        }
        Collections.reverse(hierarchy);

        Map<String, MethodInfo> effective = new LinkedHashMap<>();
        for (ClassInfo declaringClass : hierarchy) {
            List<MethodInfo> methods = new ArrayList<>(declaringClass.methodsInDeclarationOrder());
            for (MethodInfo method : methods) {
                if (method.name().startsWith("<") || isSyntheticNonBridge(method)) {
                    continue;
                }

                String signature = signature(method);
                MethodInfo inherited = effective.get(signature);
                if (inherited != null && overrides(method, inherited)) {
                    // Per the specification, an unannotated override suppresses
                    // the inherited phase annotation. A compiler bridge method
                    // is retained for this override check because generic
                    // overrides use the erased superclass signature.
                    effective.remove(signature);
                }

                if (isBridge(method)) {
                    // Bridge methods only carry erased override information.
                    // The corresponding source method is visited separately.
                    continue;
                }

                List<DotName> declaredPhases = declaredPhaseAnnotations(method);
                if (declaredPhases.size() > 1) {
                    errors.add(declaringClass.name() + "#" + method.name()
                            + ": a lifecycle method may declare only one phase annotation; found "
                            + declaredPhases);
                }
                if (!declaredPhases.isEmpty()) {
                    boolean inheritedFromAnotherClass = !declaringClass.name().equals(agentClass.name());
                    if (!inheritedFromAnotherClass
                            || (!Modifier.isPrivate(method.flags()) && !Modifier.isStatic(method.flags()))) {
                        effective.put(signature, method);
                    }
                }
            }
        }

        // LinkedHashMap preserves the superclass-to-subclass traversal and
        // each class's bytecode declaration order for the later lifecycle runner.
        return List.copyOf(effective.values());
    }

    private static boolean isBridge(MethodInfo method) {
        // JVMS ACC_BRIDGE.
        return (method.flags() & 0x0040) != 0;
    }

    private static boolean isSyntheticNonBridge(MethodInfo method) {
        // JVMS ACC_SYNTHETIC. Bridge methods are handled separately because
        // they preserve erased override signatures for generic methods.
        return (method.flags() & 0x1000) != 0 && !isBridge(method);
    }

    private static boolean overrides(MethodInfo candidate, MethodInfo inherited) {
        if (Modifier.isPrivate(inherited.flags()) || Modifier.isStatic(inherited.flags())
                || Modifier.isStatic(candidate.flags()) || Modifier.isPrivate(candidate.flags())) {
            return false;
        }
        int inheritedFlags = inherited.flags();
        if (!Modifier.isPublic(inheritedFlags) && !Modifier.isProtected(inheritedFlags)) {
            return packageName(inherited.declaringClass().name())
                    .equals(packageName(candidate.declaringClass().name()));
        }
        return true;
    }

    private static String packageName(DotName name) {
        String className = name.toString();
        int separator = className.lastIndexOf('.');
        return separator < 0 ? "" : className.substring(0, separator);
    }

    private static String signature(MethodInfo method) {
        // Use erased parameter names: Java overriding is based on the erased
        // signature, not the source-level generic type spelling.
        return method.name() + method.parameterTypes().stream()
                .map(type -> type.name().toString())
                .toList();
    }

    private static List<DotName> declaredPhaseAnnotations(MethodInfo method) {
        return method.annotations().stream()
                .filter(annotation -> annotation.target().kind() == AnnotationTarget.Kind.METHOD)
                .map(AnnotationInstance::name)
                .filter(PHASE_ANNOTATION_SET::contains)
                .distinct()
                .toList();
    }

    private static List<MethodInfo> methodsWith(List<MethodInfo> methods, DotName annotation) {
        return methods.stream()
                .filter(method -> declaredPhaseAnnotations(method).contains(annotation))
                .toList();
    }

    private static void validateMethod(ClassInfo agentClass, MethodInfo method, List<String> errors) {
        List<DotName> phases = declaredPhaseAnnotations(method);
        if (phases.isEmpty()) {
            return;
        }

        String location = agentClass.name() + "#" + method.name();
        if (Modifier.isStatic(method.flags())) {
            errors.add(location + ": lifecycle methods must be instance methods");
        }

        if (phases.contains(TRIGGER) && method.parametersCount() != 1) {
            errors.add(location + ": @Trigger must declare exactly one event parameter");
        }
        if ((phases.contains(OUTCOME) || phases.contains(ON_EXCEPTION))
                && method.returnType().kind() != Type.Kind.VOID) {
            errors.add(location + ": @" + (phases.contains(OUTCOME) ? "Outcome" : "OnException")
                    + " methods must return void");
        }
        if (phases.contains(ON_EXCEPTION) && method.parametersCount() == 0) {
            errors.add(location + ": @OnException must declare the exception as its first parameter");
        }
    }

    record AgentDescriptor(String className, String triggerMethodName, String triggerEventTypeName) {
    }
}
