package project.chatbot;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RateLimitingFilterTest {

    @Test
    void staticResourcesAreNotRateLimited() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter();

        for (int i = 0; i < 15; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/index.html");
            req.setRemoteAddr("192.168.1.50");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }
    }

    @Test
    void apiEndpointsAllowTenRequestsAndReturn429OnEleventh() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter();

        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/chat/sessions");
            req.setRemoteAddr("192.168.1.99");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest eleventh = new MockHttpServletRequest("GET", "/api/chat/sessions");
        eleventh.setRemoteAddr("192.168.1.99");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(eleventh, res, new MockFilterChain());
        assertEquals(429, res.getStatus());
    }
}
