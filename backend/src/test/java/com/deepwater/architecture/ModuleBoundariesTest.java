package com.deepwater.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestController;

/**
 * Deepwater is a modular monolith: one deployable, one top-level package per module. These rules keep the modules
 * honest, so a later split (or a new product) does not first have to untangle them. Layers, from the bottom:
 * <ol>
 *   <li>{@code common}: cross-cutting web infrastructure; depends on no module.</li>
 *   <li>{@code platform}: accounts, sign-in, the shared person profile; depends only on {@code common}.</li>
 *   <li>Products: {@code echo, amber, harbor, exam, writing, pricing, savour, news}; may use {@code platform} and each
 *       other's
 *       public services, never the AI or API layers above them.</li>
 *   <li>AI and API adapters: {@code tools, assistant, mcp, workspace, api, notify}.</li>
 * </ol>
 * A product offers AI tools by implementing {@code tools.ToolProvider}; that is the one allowed upward reference.
 */
@AnalyzeClasses(packages = "com.deepwater", importOptions = ImportOption.DoNotIncludeTests.class)
class ModuleBoundariesTest {
    private static final String[] PRODUCTS = {
        "com.deepwater.echo..",
        "com.deepwater.amber..",
        "com.deepwater.harbor..",
        "com.deepwater.exam..",
        "com.deepwater.writing..",
        "com.deepwater.pricing..",
        "com.deepwater.savour..",
        "com.deepwater.news.."
    };
    private static final String[] ADAPTERS = {
        "com.deepwater.assistant..",
        "com.deepwater.mcp..",
        "com.deepwater.workspace..",
        "com.deepwater.api..",
        "com.deepwater.notify.."
    };

    @ArchTest
    static final ArchRule modulesHaveNoCycles =
            slices().matching("com.deepwater.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule commonDependsOnNoModule = noClasses()
            .that()
            .resideInAPackage("com.deepwater.common..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(concat(PRODUCTS, ADAPTERS, "com.deepwater.platform..", "com.deepwater.tools.."));

    @ArchTest
    static final ArchRule platformDependsOnNoProduct = noClasses()
            .that()
            .resideInAPackage("com.deepwater.platform..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(concat(PRODUCTS, ADAPTERS, "com.deepwater.tools.."));

    @ArchTest
    static final ArchRule productsDoNotReachUpIntoAdapters = noClasses()
            .that()
            .resideInAnyPackage(PRODUCTS)
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(ADAPTERS);

    @ArchTest
    static final ArchRule controllersDoNotRunSql = noClasses()
            .that()
            .areAnnotatedWith(RestController.class)
            .should()
            .dependOnClassesThat()
            .areAssignableTo(JdbcTemplate.class)
            .because("SQL belongs in services, so every endpoint goes through the same rules");

    @ArchTest
    static final ArchRule controllersAreNotUsedByOtherClasses = classes()
            .that()
            .areAnnotatedWith(RestController.class)
            .should()
            .onlyHaveDependentClassesThat()
            .haveNameMatching(".*Controller.*")
            .because("shared code belongs in a service or in common, not in another module's controller");

    @ArchTest
    static final ArchRule endpointsReturnTypedResponses = methods()
            .that()
            .areDeclaredInClassesThat()
            .areAnnotatedWith(RestController.class)
            .and()
            .arePublic()
            .or()
            .areDeclaredInClassesThat()
            .areAnnotatedWith(RestController.class)
            .and()
            .arePackagePrivate()
            .should()
            .notHaveRawReturnType(Map.class)
            .because(
                    "a record documents the API contract and the compiler checks it; Map<String, Object> does neither");

    private static String[] concat(String[] a, String[] b, String... more) {
        String[] out = new String[a.length + b.length + more.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        System.arraycopy(more, 0, out, a.length + b.length, more.length);
        return out;
    }
}
