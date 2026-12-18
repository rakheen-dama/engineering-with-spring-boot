package com.engineeringwithspringboot.showcase.digitalwallet.funding.web;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.InvalidInput;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import java.util.regex.Pattern;

/**
 * On whose behalf a request is made. The gateway says so in {@code X-User-Id}, and only its token opens the paths that
 * read it (contracts/README.md, "Who is calling").
 */
public final class Caller {

    public static final String HEADER = "X-User-Id";
    private static final String OPERATOR = "operator";
    private static final Pattern USER = Pattern.compile("usr_[0-9A-Za-z]{24}");

    private Caller() {
    }

    public static String person(String header) {
        if (OPERATOR.equals(header)) {
            throw new Refused(Code.WRONG_ROLE, "the operator has no wallet");
        }
        if (header == null || !USER.matcher(header).matches()) {
            throw new InvalidInput(HEADER, "must name the person this is for");
        }
        return header;
    }

    public static void operator(String header) {
        if (header == null) {
            throw new InvalidInput(HEADER, "must name who this is for");
        }
        if (!OPERATOR.equals(header)) {
            throw new Refused(Code.WRONG_ROLE, "the books are the operator's");
        }
    }
}
