package com.spotify.demo;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.web.SecurityFilterChain;

import jakarta.servlet.http.HttpServletRequest;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            ClientRegistrationRepository clientRegistrationRepository) throws Exception {

        OAuth2AuthorizationRequestResolver resolver =
                new NoPkceAuthorizationRequestResolver(clientRegistrationRepository,
                        "/oauth2/authorization");

        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/error").permitAll()
                .anyRequest().authenticated()
            )
            .oauth2Login(oauth2 -> oauth2
                .authorizationEndpoint(endpoint -> endpoint
                    .authorizationRequestResolver(resolver)
                )
            );

        return http.build();
    }

    /**
     * Resolver personalizado que elimina el PKCE (code_challenge) de la petición.
     * Spotify con client_secret_basic no necesita PKCE y lo rechaza.
     */
    static class NoPkceAuthorizationRequestResolver implements OAuth2AuthorizationRequestResolver {

        private final DefaultOAuth2AuthorizationRequestResolver delegate;

        NoPkceAuthorizationRequestResolver(ClientRegistrationRepository repo, String baseUri) {
            this.delegate = new DefaultOAuth2AuthorizationRequestResolver(repo, baseUri);
        }

        @Override
        public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
            OAuth2AuthorizationRequest req = delegate.resolve(request);
            return removepkce(req);
        }

        @Override
        public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
            OAuth2AuthorizationRequest req = delegate.resolve(request, clientRegistrationId);
            return removepkce(req);
        }

        private OAuth2AuthorizationRequest removepkce(OAuth2AuthorizationRequest req) {
            if (req == null) return null;
            return OAuth2AuthorizationRequest.from(req)
                    .attributes(attrs -> {
                        attrs.remove("code_challenge");
                        attrs.remove("code_challenge_method");
                        attrs.remove("code_verifier");
                    })
                    .additionalParameters(params -> {
                        params.remove("code_challenge");
                        params.remove("code_challenge_method");
                    })
                    .build();
        }
    }
}

