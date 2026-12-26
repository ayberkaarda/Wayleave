package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import dev.wayleave.client.WayleaveClient;
import dev.wayleave.client.spring.WayleaveAuthorization;
import jakarta.servlet.Filter;
import java.net.URI;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Another application, with its own users, that lets Wayleave decide. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import({Infrastructure.class, Api.class})
class SpringSecurityTest {

    @Autowired
    Api api;

    @LocalServerPort
    int port;

    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class OtherApplication {

        @Bean
        WayleaveAuthorization wayleave(WayleaveClient client) {
            return new WayleaveAuthorization(client);
        }

        @Bean
        static MethodSecurityExpressionHandler expressions(WayleaveAuthorization wayleave) {
            var handler = new DefaultMethodSecurityExpressionHandler();
            handler.setPermissionEvaluator(wayleave);
            return handler;
        }

        @Bean
        SecurityFilterChain rules(HttpSecurity http, WayleaveAuthorization wayleave) throws Exception {
            return http.authorizeHttpRequests(requests -> requests.requestMatchers("/by-url/{id}")
                            .access(wayleave.allows("document:{id}", "viewer"))
                            .anyRequest()
                            .authenticated())
                    .httpBasic(Customizer.withDefaults())
                    .build();
        }

        @Bean
        UserDetailsService users() {
            return new InMemoryUserDetailsManager(
                    User.withUsername("anna").password("{noop}x").build(),
                    User.withUsername("eve").password("{noop}x").build(),
                    // Everybody in the group, if somebody could sign in with such a name.
                    User.withUsername("x#member").password("{noop}x").build());
        }

        @RestController
        static class Documents {

            @GetMapping("/by-url/{id}")
            String byUrl(@PathVariable String id) {
                return id;
            }

            @GetMapping("/by-method/{id}")
            @PreAuthorize("hasPermission(#id, 'document', 'viewer')")
            public String byMethod(@PathVariable String id) {
                return id;
            }

            @GetMapping("/not/{id}")
            @PreAuthorize("!hasPermission(#id, 'document', 'viewer')")
            public String not(@PathVariable String id) {
                return id;
            }
        }
    }

    private static int status(MockMvcTester mvc, String path, String user) {
        String basic =
                Base64.getEncoder().encodeToString((user + ":x").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return mvc.get()
                .uri(path)
                .header("Authorization", "Basic " + basic)
                .exchange()
                .getResponse()
                .getStatus();
    }

    private static AnnotationConfigWebApplicationContext application(WayleaveClient client) {
        var context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.addBeanFactoryPostProcessor(beans -> beans.registerSingleton("wayleaveClient", client));
        context.register(OtherApplication.class, OtherApplication.Documents.class);
        context.refresh();
        return context;
    }

    private static MockMvcTester tester(AnnotationConfigWebApplicationContext context) {
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class));
        MockMvc mvc = builder.build();
        return MockMvcTester.create(mvc);
    }

    @Test
    void anotherApplicationAsksWayleave() {
        Client tenant = api.documents();
        tenant.touch("document:a#viewer@user:anna");
        WayleaveClient client = new WayleaveClient(URI.create("http://127.0.0.1:" + port), tenant.secret());
        try (var context = application(client)) {
            MockMvcTester mvc = tester(context);
            for (String path : new String[] {"/by-url/a", "/by-method/a"}) {
                assertThat(status(mvc, path, "anna")).as(path).isEqualTo(200);
                assertThat(status(mvc, path, "eve")).as(path).isEqualTo(403);
                assertThat(status(mvc, path, "x#member")).as(path).isEqualTo(403);
                assertThat(mvc.get().uri(path).exchange().getResponse().getStatus())
                        .as(path)
                        .isEqualTo(401);
            }
            assertThat(status(mvc, "/not/a", "eve")).isEqualTo(200);
            // Access that is taken away is gone with the next request.
            tenant.delete("document:a#viewer@user:anna");
            assertThat(status(mvc, "/by-url/a", "anna")).isEqualTo(403);
        }
    }

    /** Also for a rule that is turned around: without an answer nobody gets in. */
    @Test
    void withoutAnAnswerNobodyGetsIn() {
        WayleaveClient away = new WayleaveClient(URI.create("http://127.0.0.1:1"), "key", Duration.ofSeconds(1));
        try (var context = application(away)) {
            MockMvcTester mvc = tester(context);
            for (String path : new String[] {"/by-url/a", "/by-method/a", "/not/a"}) {
                assertThat(status(mvc, path, "anna")).as(path).isEqualTo(403);
            }
        }
    }
}
