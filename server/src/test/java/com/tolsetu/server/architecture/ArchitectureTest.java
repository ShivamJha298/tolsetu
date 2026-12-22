package com.tolsetu.server.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

/**
 * Structural rules for the server (see ADR 0001). They read the compiled main classes only. A rule that fails is a
 * real violation: fix the code, never the rule. Every controller rule must match at least one class, so a rule
 * cannot pass by matching nothing.
 */
class ArchitectureTest {

	private static final String ROOT = "com.tolsetu.server";

	private static final String CONTROLLER = "org.springframework.stereotype.Controller";

	/** Packages a controller may use besides its own feature: the framework, the JDK and the shared basics. */
	private static final String[] CONTROLLER_ALLOWED_PREFIXES = { "java.", "javax.", "org.springframework.", "jakarta.",
			"tools.jackson.", "org.slf4j.", ROOT + ".common.", ROOT + ".security." };

	private static JavaClasses main;

	@BeforeAll
	static void importMainClasses() {
		main = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests()).importPackages(ROOT);
	}

	@Test
	void featurePackagesHaveNoCycles() {
		slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(main);
	}

	@Test
	void controllersNeverTouchRepositoriesOrEntities() {
		classes().that()
			.areMetaAnnotatedWith(CONTROLLER)
			.should(notDependOn("repositories and entities", ArchitectureTest::isRepositoryOrEntity))
			.check(main);
	}

	@Test
	void controllersDependOnlyOnServicesDtosAndTheSharedBasics() {
		classes().that().areMetaAnnotatedWith(CONTROLLER).should(new ArchCondition<JavaClass>(
				"depend only on the JDK, the framework, common, security, their own package or a *Service") {
			@Override
			public void check(JavaClass controller, ConditionEvents events) {
				for (Dependency dependency : controller.getDirectDependenciesFromSelf()) {
					JavaClass target = dependency.getTargetClass();
					if (!allowedForController(controller, target)) {
						events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
					}
				}
			}
		}).check(main);
	}

	@Test
	void commonDependsOnNoFeature() {
		noClasses().that()
			.resideInAPackage(ROOT + ".common..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage(ROOT + ".capture..", ROOT + ".ticket..", ROOT + ".audit..", ROOT + ".security..")
			.check(main);
	}

	@Test
	void securityDependsOnNoBusinessFeature() {
		noClasses().that()
			.resideInAPackage(ROOT + ".security..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage(ROOT + ".capture..", ROOT + ".ticket..", ROOT + ".audit..")
			.check(main);
	}

	@Test
	void noFieldInjection() {
		noFields().should()
			.beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired")
			.orShould()
			.beAnnotatedWith("org.springframework.beans.factory.annotation.Value")
			.orShould()
			.beAnnotatedWith("jakarta.inject.Inject")
			.orShould()
			.beAnnotatedWith("jakarta.annotation.Resource")
			.orShould()
			.beAnnotatedWith("jakarta.persistence.PersistenceContext")
			.check(main);
	}

	@Test
	void controllersArePackagePrivate() {
		classes().that().areMetaAnnotatedWith(CONTROLLER).should().bePackagePrivate().check(main);
	}

	private static boolean isRepositoryOrEntity(JavaClass target) {
		return target.isAssignableTo("org.springframework.data.repository.Repository")
				|| target.isAnnotatedWith("jakarta.persistence.Entity")
				|| target.isAnnotatedWith("jakarta.persistence.MappedSuperclass")
				|| target.isAnnotatedWith("jakarta.persistence.Embeddable");
	}

	private static boolean allowedForController(JavaClass controller, JavaClass target) {
		if (target.getPackageName().equals(controller.getPackageName())) {
			return true;
		}
		if (target.getSimpleName().endsWith("Service")) {
			return true;
		}
		String name = target.getFullName();
		for (String prefix : CONTROLLER_ALLOWED_PREFIXES) {
			if (name.startsWith(prefix)) {
				return true;
			}
		}
		return false;
	}

	private static ArchCondition<JavaClass> notDependOn(String what,
			java.util.function.Predicate<JavaClass> forbidden) {
		return new ArchCondition<>("not depend on " + what) {
			@Override
			public void check(JavaClass item, ConditionEvents events) {
				for (Dependency dependency : item.getDirectDependenciesFromSelf()) {
					if (forbidden.test(dependency.getTargetClass())) {
						events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
					}
				}
			}
		};
	}

}
