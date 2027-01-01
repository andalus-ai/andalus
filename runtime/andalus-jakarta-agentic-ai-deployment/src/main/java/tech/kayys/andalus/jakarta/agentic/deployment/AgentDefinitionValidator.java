package tech.kayys.andalus.jakarta.agentic.deployment;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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
    private static final DotName OBSERVES = DotName.createSimple("jakarta.enterprise.event.Observes");
    private static final DotName DECISION = DotName.createSimple("jakarta.ai.agent.Decision");
    private static final DotName ACTION = DotName.createSimple("jakarta.ai.agent.Action");
    private static final DotName OUTCOME = DotName.createSimple("jakarta.ai.agent.Outcome");
    private static final DotName ON_EXCEPTION = DotName.createSimple("jakarta.ai.agent.OnException");
    private static final DotName PRIORITY = DotName.createSimple("jakarta.annotation.Priority");

    private static final List<DotName> PHASE_ANNOTATIONS =
            List.of(TRIGGER, DECISION, ACTION, OUTCOME, ON_EXCEPTION);
    private static final Set<DotName> PHASE_ANNOTATION_SET = Set.copyOf(PHASE_ANNOTATIONS);
    private static final DotName OBJECT = DotName.createSimple(Object.class.getName());
    private static final DotName THROWABLE = DotName.createSimple(Throwable.class.getName());
    private static final DotName STRING = DotName.createSimple(String.class.getName());

    /**
     * JDK exception hierarchy edges commonly absent from an application index.
     * Unknown JDK types are not guessed from their names.
     */
    private static final Map<DotName, DotName> KNOWN_JDK_EXCEPTION_SUPERTYPES = Map.ofEntries(
            Map.entry(DotName.createSimple("java.lang.Exception"), THROWABLE),
            Map.entry(DotName.createSimple("java.lang.RuntimeException"), DotName.createSimple("java.lang.Exception")),
            Map.entry(DotName.createSimple("java.lang.Error"), THROWABLE),
            Map.entry(DotName.createSimple("java.lang.IllegalArgumentException"), DotName.createSimple("java.lang.RuntimeException")),
            Map.entry(DotName.createSimple("java.lang.IllegalStateException"), DotName.createSimple("java.lang.RuntimeException")),
            Map.entry(DotName.createSimple("java.lang.NullPointerException"), DotName.createSimple("java.lang.RuntimeException")),
            Map.entry(DotName.createSimple("java.lang.IndexOutOfBoundsException"), DotName.createSimple("java.lang.RuntimeException")),
            Map.entry(DotName.createSimple("java.lang.UnsupportedOperationException"), DotName.createSimple("java.lang.RuntimeException")),
            Map.entry(DotName.createSimple("java.lang.AssertionError"), DotName.createSimple("java.lang.Error")),
            Map.entry(DotName.createSimple("java.lang.LinkageError"), DotName.createSimple("java.lang.Error")),
            Map.entry(DotName.createSimple("java.lang.ReflectiveOperationException"), DotName.createSimple("java.lang.Exception")),
            Map.entry(DotName.createSimple("java.lang.InterruptedException"), DotName.createSimple("java.lang.Exception")),
            Map.entry(DotName.createSimple("java.io.IOException"), DotName.createSimple("java.lang.Exception")));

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
                validateMethod(agentClass, method, index, errors);
            }
            validateExecutionOrdering(agentClass, phaseMethods, errors);

            if (triggers.size() == 1 && triggers.get(0).parametersCount() == 1) {
                MethodInfo trigger = triggers.get(0);
                descriptors.add(new AgentDescriptor(
                        agentClass.name().toString(),
                        trigger,
                        trigger.parameterType(0),
                        orderedExecutionMethods(phaseMethods)));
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
                    effective.remove(signature);
                }

                if (isBridge(method)) {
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

        return List.copyOf(effective.values());
    }

    private static boolean isBridge(MethodInfo method) {
        return (method.flags() & 0x0040) != 0; // JVMS ACC_BRIDGE
    }

    private static boolean isSyntheticNonBridge(MethodInfo method) {
        return (method.flags() & 0x1000) != 0 && !isBridge(method); // JVMS ACC_SYNTHETIC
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

    /**
     * Enforces the RC1 consistency rule across the combined Decision/Action
     * sequence. Jandex exposes explicitly written annotation members; an
     * omitted default order is therefore distinguishable from order=0.
     */
    private static void validateExecutionOrdering(
            ClassInfo agentClass,
            List<MethodInfo> phaseMethods,
            List<String> errors) {
        List<MethodInfo> orderedPhases = phaseMethods.stream()
                .filter(method -> {
                    List<DotName> phases = declaredPhaseAnnotations(method);
                    return phases.contains(DECISION) || phases.contains(ACTION);
                })
                .toList();

        boolean explicitOrderingUsed = orderedPhases.stream()
                .anyMatch(AgentDefinitionValidator::hasExplicitOrdering);
        if (!explicitOrderingUsed) {
            return;
        }

        for (MethodInfo method : orderedPhases) {
            if (!hasExplicitOrdering(method)) {
                errors.add(agentClass.name() + "#" + method.name()
                        + ": every @Decision/@Action method must declare either "
                        + "@Priority or an explicit order when any method is explicitly ordered");
            }
        }
    }

    /** Stable sort: equal order keys retain effective source declaration order. */
    private static List<MethodInfo> orderedExecutionMethods(List<MethodInfo> phaseMethods) {
        return phaseMethods.stream()
                .filter(method -> {
                    List<DotName> phases = declaredPhaseAnnotations(method);
                    return phases.contains(DECISION) || phases.contains(ACTION);
                })
                .sorted(Comparator.comparingInt(AgentDefinitionValidator::executionOrder))
                .toList();
    }

    private static int executionOrder(MethodInfo method) {
        AnnotationInstance priority = method.annotations().stream()
                .filter(a -> a.target().kind() == AnnotationTarget.Kind.METHOD && a.name().equals(PRIORITY))
                .findFirst().orElse(null);
        if (priority != null) {
            var value = priority.value("value");
            if (value == null) {
                throw new IllegalStateException("@Priority on " + method + " has no value");
            }
            return value.asInt();
        }
        for (DotName phase : List.of(DECISION, ACTION)) {
            AnnotationInstance annotation = method.annotations().stream()
                    .filter(a -> a.target().kind() == AnnotationTarget.Kind.METHOD && a.name().equals(phase))
                    .findFirst().orElse(null);
            if (annotation != null) {
                var order = annotation.value("order");
                return order == null ? 0 : order.asInt();
            }
        }
        return 0;
    }

    private static boolean hasExplicitOrdering(MethodInfo method) {
        return hasMethodAnnotation(method, PRIORITY)
                || hasExplicitOrder(method, DECISION)
                || hasExplicitOrder(method, ACTION);
    }

    private static boolean hasExplicitOrder(MethodInfo method, DotName phaseAnnotation) {
        return method.annotations().stream()
                .filter(annotation -> annotation.target().kind() == AnnotationTarget.Kind.METHOD)
                .filter(annotation -> annotation.name().equals(phaseAnnotation))
                .anyMatch(annotation -> annotation.value("order") != null);
    }

    private static boolean hasMethodAnnotation(MethodInfo method, DotName annotationName) {
        return method.annotations().stream()
                .anyMatch(annotation -> annotation.target().kind() == AnnotationTarget.Kind.METHOD
                        && annotation.name().equals(annotationName));
    }

    private static void validateMethod(ClassInfo agentClass, MethodInfo method, IndexView index, List<String> errors) {
        List<DotName> phases = declaredPhaseAnnotations(method);
        if (phases.isEmpty()) {
            return;
        }

        String location = agentClass.name() + "#" + method.name();
        if (Modifier.isStatic(method.flags())) {
            errors.add(location + ": lifecycle methods must be instance methods");
        }

        if (Modifier.isPrivate(method.flags())) {
            errors.add(location + ": lifecycle methods must not be private; CDI method invokers cannot target private methods");
        }

        if (phases.contains(TRIGGER) && method.parametersCount() != 1) {
            errors.add(location + ": @Trigger must declare exactly one event parameter");
        }
        if (phases.contains(TRIGGER) && method.parametersCount() == 1
                && method.annotations().stream().anyMatch(annotation ->
                        annotation.target().kind() == AnnotationTarget.Kind.METHOD_PARAMETER
                                && annotation.target().asMethodParameter().position() == 0
                                && OBSERVES.equals(annotation.name()))) {
            errors.add(location + ": explicit @Observes on @Trigger is not supported by this Quarkus observer adapter yet");
        }
        if ((phases.contains(OUTCOME) || phases.contains(ON_EXCEPTION))
                && method.returnType().kind() != Type.Kind.VOID) {
            errors.add(location + ": @" + (phases.contains(OUTCOME) ? "Outcome" : "OnException")
                    + " methods must return void");
        }
        if (phases.contains(ON_EXCEPTION)) {
            if (method.parametersCount() == 0) {
                errors.add(location + ": @OnException must declare the exception as its first parameter");
            } else {
                Boolean throwable = isThrowableType(method.parameterType(0), index);
                if (Boolean.FALSE.equals(throwable)) {
                    errors.add(location + ": the first @OnException parameter must be Throwable or a subtype; found "
                            + method.parameterType(0));
                }
            }
        }
    }

    /**
     * Returns true/false when the indexed hierarchy proves assignability, or
     * null when an ancestor is unavailable. Unknown hierarchies are not rejected:
     * java.base types are commonly absent from the combined application index.
     */
    private static Boolean isThrowableType(Type type, IndexView index) {
        if (type.kind() != Type.Kind.CLASS && type.kind() != Type.Kind.PARAMETERIZED_TYPE) {
            return false;
        }

        DotName currentName = type.name();
        Set<DotName> visited = new java.util.HashSet<>();
        while (currentName != null && visited.add(currentName)) {
            if (THROWABLE.equals(currentName)) {
                return true;
            }
            if (OBJECT.equals(currentName) || STRING.equals(currentName)) {
                return false;
            }

            DotName knownParent = KNOWN_JDK_EXCEPTION_SUPERTYPES.get(currentName);
            if (knownParent != null) {
                currentName = knownParent;
                continue;
            }

            ClassInfo currentClass = index.getClassByName(currentName);
            if (currentClass == null) {
                return null;
            }
            currentName = currentClass.superName();
        }
        return false;
    }

    record AgentDescriptor(String className, MethodInfo triggerMethod, Type triggerEventType,
            List<MethodInfo> orderedExecutionMethods) {
        String triggerMethodName() {
            return triggerMethod.name();
        }

        String triggerEventTypeName() {
            return triggerEventType.name().toString();
        }
    }
}
