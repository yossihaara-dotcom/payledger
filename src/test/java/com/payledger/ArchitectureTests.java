package com.payledger;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

class ArchitectureTests {

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.payledger");

    @Test
    void modulesShouldBeFreeOfCycles() {
        slices()
                .matching("com.payledger.(*)..")
                .should()
                .beFreeOfCycles()
                .check(CLASSES);
    }

    @Test
    void controllersShouldNotDependOnRepositories() {
        noClasses()
                .that().areAnnotatedWith(RestController.class)
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .check(CLASSES);
    }

    @Test
    void internalPackagesMustStayEncapsulatedWithinTheirOwnModule() {
        List<String> modules = List.of("account", "ledger", "transfer", "idempotency", "webhook", "outbox");
        for (String module : modules) {
            String internalPkg = "com.payledger." + module + ".internal..";
            String ownModulePkg = "com.payledger." + module + "..";
            noClasses()
                    .that().resideOutsideOfPackage(ownModulePkg)
                    .should().dependOnClassesThat().resideInAPackage(internalPkg)
                    .allowEmptyShould(true)
                    .check(CLASSES);
        }
    }

    @Test
    void moneyAndLedgerClassesMustNotUseFloatingPointTypes() {
        ArchCondition<JavaClass> noFloatingPointMembers = new ArchCondition<>("not use float or double types") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                item.getFields().forEach(field -> {
                    String type = field.getRawType().getName();
                    if (type.equals("double") || type.equals("float")
                            || type.equals("java.lang.Double") || type.equals("java.lang.Float")) {
                        events.add(SimpleConditionEvent.violated(field,
                                field.getFullName() + " uses floating-point type " + type));
                    }
                });
                item.getMethods().forEach(method -> {
                    String ret = method.getRawReturnType().getName();
                    if (ret.equals("double") || ret.equals("float")
                            || ret.equals("java.lang.Double") || ret.equals("java.lang.Float")) {
                        events.add(SimpleConditionEvent.violated(method,
                                method.getFullName() + " returns floating-point type " + ret));
                    }
                    method.getRawParameterTypes().forEach(param -> {
                        String p = param.getName();
                        if (p.equals("double") || p.equals("float")
                                || p.equals("java.lang.Double") || p.equals("java.lang.Float")) {
                            events.add(SimpleConditionEvent.violated(method,
                                    method.getFullName() + " accepts floating-point parameter " + p));
                        }
                    });
                });
            }
        };

        classes()
                .that().resideInAnyPackage("com.payledger.ledger..", "com.payledger.transfer..")
                .or().haveSimpleName("Money")
                .should(noFloatingPointMembers)
                .allowEmptyShould(true)
                .check(CLASSES);
    }
}
