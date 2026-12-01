package org.openphc.nextstep.registry.member;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.openphc.nextstep.registry.api.ApiError;
import org.openphc.nextstep.registry.api.ApiException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Member search and open under /api/members (OPHC-184 path rule; OPHC-58 rules). */
@RestController
@RequestMapping("/api/members")
class MemberController {

    /** At least 3 characters with a letter (Dr Garima, 30 Nov); digits only would search by phone. */
    private static final Pattern NAME = Pattern.compile("^(?=.*\\p{L})[\\p{L}\\p{M} .'-]{3,100}$");
    /** A prefix of the 10-digit number staff type, from 3 digits. */
    private static final Pattern PHONE = Pattern.compile("^[0-9]{3,10}$");
    /** How she was found, for the audit log. Add "qr" when QR search exists (OPHC-58). */
    private static final Set<String> FOUND_BY = Set.of("name", "phone", "id");

    /** In the body, not the URL, so names and phones never reach proxy or ingress access logs. */
    record SearchRequest(String name, String phone, Integer limit) {}

    record SearchResponse(List<MemberService.SearchResult> members) {}

    private final MemberService members;

    MemberController(MemberService members) {
        this.members = members;
    }

    /** Exactly one of name or phone. ABHA and QR come later (OPHC-58). */
    @PostMapping("/search")
    SearchResponse search(@AuthenticationPrincipal Jwt jwt, @RequestBody SearchRequest body) {
        String n = body.name() == null ? null : body.name().strip();
        String p = body.phone() == null ? null : body.phone().strip();
        int limit = body.limit() == null ? 20 : body.limit();
        if ((n == null) == (p == null) || limit < 1 || limit > 50) throw new ApiException(ApiError.VALIDATION_FAILED);
        String query = n != null ? valid(NAME, n) : valid(PHONE, p);
        return new SearchResponse(members.search(userId(jwt), query, limit));
    }

    /** Full details, read-only. A member outside the caller's reach is reported as not found. */
    @GetMapping("/{id}")
    MemberService.Member open(@AuthenticationPrincipal Jwt jwt,
                              @PathVariable UUID id,
                              @RequestParam(defaultValue = "id") String foundBy) {
        if (!FOUND_BY.contains(foundBy)) throw new ApiException(ApiError.VALIDATION_FAILED);
        return members.open(userId(jwt), id, foundBy)
                .orElseThrow(() -> new ApiException(ApiError.MEMBER_NOT_FOUND));
    }

    private static UUID userId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ApiException(ApiError.UNAUTHENTICATED);
        }
    }

    private static String valid(Pattern pattern, String value) {
        if (!pattern.matcher(value).matches()) throw new ApiException(ApiError.VALIDATION_FAILED);
        return value;
    }
}
