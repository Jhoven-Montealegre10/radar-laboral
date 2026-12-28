package com.radar;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpSession;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/linkedin")
class LinkedInApi {
    private record LinkRequest(String state, long profile, long actor, Instant expires) {}
    private final JdbcTemplate db;
    private final Integrations integrations;

    private final Accounts accounts;

    LinkedInApi(JdbcTemplate db, Integrations integrations, Accounts accounts) {
        this.db = db;
        this.accounts = accounts;
        this.integrations = integrations;
    }

    @PostMapping("/profiles/{id}")
    java.util.Map<String, String> connect(@PathVariable long id, HttpSession session, Authentication auth) {
        if (!integrations.linkedinEnabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        var user = Accounts.identity(auth);
        WorkspaceApi.require(accounts.canAccessProfile(user, id));
        String state = UUID.randomUUID().toString();
        session.setAttribute("linkedin.request", new LinkRequest(state, id, user.id, Instant.now().plusSeconds(600)));
        String url = UriComponentsBuilder.fromUriString("https://www.linkedin.com/oauth/v2/authorization")
                .queryParam("response_type", "code").queryParam("client_id", integrations.clientId)
                .queryParam("redirect_uri", integrations.redirect).queryParam("scope", "openid profile")
                .queryParam("state", state).build().encode().toUriString();
        return java.util.Map.of("url", url);
    }

    @GetMapping("/callback")
    ResponseEntity<Void> callback(@RequestParam(defaultValue="") String code,
                                  @RequestParam(defaultValue="") String state, HttpSession session, Authentication auth) {
        var request = (LinkRequest) session.getAttribute("linkedin.request");
        session.removeAttribute("linkedin.request");
        if (request == null || !request.state().equals(state) || request.expires().isBefore(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La autorización caducó o no es válida.");
        }
        var user = Accounts.identity(auth);
        WorkspaceApi.require(request.actor() == user.id && accounts.canAccessProfile(user, request.profile()));
        if (code.isBlank()) return redirect(request.profile(), "cancelled");
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("redirect_uri", integrations.redirect);
        form.add("client_id", integrations.clientId);
        form.add("client_secret", integrations.clientSecret);
        try {
            var token = integrations.http.post().uri("https://www.linkedin.com/oauth/v2/accessToken")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(JsonNode.class);
            if (token == null || token.path("access_token").asText().isBlank()) return redirect(request.profile(), "error");
            var identity = integrations.http.get().uri("https://api.linkedin.com/v2/userinfo")
                    .headers(headers -> headers.setBearerAuth(token.path("access_token").asText()))
                    .retrieve().body(JsonNode.class);
            if (identity == null || identity.path("sub").asText().isBlank()) return redirect(request.profile(), "error");
            db.update("update profiles set linkedin_subject=?,linkedin_name=? where id=?", identity.path("sub").asText(),
                    identity.path("name").asText("Cuenta conectada"), request.profile());
            return redirect(request.profile(), "connected");
        } catch (RestClientException exception) {
            return redirect(request.profile(), "error");
        }
    }

    @DeleteMapping("/profiles/{id}")
    void disconnect(@PathVariable long id, Authentication auth) {
        WorkspaceApi.require(accounts.canAccessProfile(Accounts.identity(auth), id));
        WorkspaceApi.require(db.update("update profiles set linkedin_subject=null,linkedin_name=null where id=?", id) > 0);
    }

    private ResponseEntity<Void> redirect(long profile, String result) {
        return ResponseEntity.status(HttpStatus.SEE_OTHER)
                .location(URI.create("/?profile=" + profile + "&linkedin=" + result)).build();
    }
}
