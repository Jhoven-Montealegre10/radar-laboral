package com.radar;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentChannelsTest {
    private static final Map<String, String> FIELDS = Map.of("name","applicant_name","email","email","resume","cv");

    @Test
    void requiresAnAuthorizedHttpsFormWithAllRequiredFields() {
        assertTrue(AgentChannels.validForm(form("https://jobs.example/apply", "token", FIELDS)));
        assertFalse(AgentChannels.validForm(form("http://jobs.example/apply", "token", FIELDS)));
        assertFalse(AgentChannels.validForm(form("https://jobs.example/apply", "", FIELDS)));
        assertFalse(AgentChannels.validForm(form("https://jobs.example/apply", "token", Map.of("email", "email"))));
        assertFalse(AgentChannels.validForm(form("https://jobs.example/apply", "token",
                Map.of("name", "same", "email", "same", "resume", "cv"))));
    }

    @Test
    void acceptsOnePlainEmailAddress() {
        assertTrue(AgentChannels.validAddress("candidate@example.com"));
        assertFalse(AgentChannels.validAddress("candidate@example.com, other@example.com"));
        assertFalse(AgentChannels.validAddress("Persona <candidate@example.com>"));
    }

    private AgentChannels.Destination form(String url, String token, Map<String,String> fields) {
        return new AgentChannels.Destination(AgentChannels.Channel.FORM, null, url, token, fields);
    }
}
