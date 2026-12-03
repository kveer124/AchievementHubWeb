package achievementhub.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.WebUtils;

@Component
class VisitorLibraries {
    private static final String SESSION_LIBRARY = VisitorLibraries.class.getName() + ".library";
    private final Library local;
    private final boolean enabled;

    VisitorLibraries(Library local, @Value("${achievementhub.visitor-mode:false}") boolean enabled) {
        this.local = local;
        this.enabled = enabled;
    }

    boolean enabled() {
        return enabled;
    }

    Library current() {
        if (!enabled) return local;
        var context = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        var session = context.getRequest().getSession();
        synchronized (WebUtils.getSessionMutex(session)) {
            var library = (Library) session.getAttribute(SESSION_LIBRARY);
            if (library == null) {
                library = new Library();
                session.setAttribute(SESSION_LIBRARY, library);
            }
            return library;
        }
    }
}
