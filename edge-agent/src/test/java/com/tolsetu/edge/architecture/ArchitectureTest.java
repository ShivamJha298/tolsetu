package com.tolsetu.edge.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * Structural rules for the edge agent (see ADR 0001). The edge has no web server and no controllers today, so the
 * controller rules may match nothing: they stay as a standing guard against web code creeping in. The server's
 * architecture test requires the same rules to match at least one class there.
 */
class ArchitectureTest {

	private static final String ROOT = "com.tolsetu.edge";

	private static final String CONTROLLER = "org.springframework.stereotype.Controller";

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
	void noFieldInjection() {
		noFields().should()
			.beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired")
			.orShould()
			.beAnnotatedWith("org.springframework.beans.factory.annotation.Value")
			.orShould()
			.beAnnotatedWith("jakarta.inject.Inject")
			.orShould()
			.beAnnotatedWith("jakarta.annotation.Resource")
			.check(main);
	}

	@Test
	void controllersNeverTouchRepositoriesOrEntities() {
		noClasses().that()
			.areMetaAnnotatedWith(CONTROLLER)
			.should()
			.dependOnClassesThat()
			.areAssignableTo("org.springframework.data.repository.Repository")
			.orShould()
			.dependOnClassesThat()
			.areAnnotatedWith("jakarta.persistence.Entity")
			.allowEmptyShould(true)
			.check(main);
	}

	@Test
	void controllersArePackagePrivate() {
		classes().that().areMetaAnnotatedWith(CONTROLLER).should().bePackagePrivate().allowEmptyShould(true).check(main);
	}

}
