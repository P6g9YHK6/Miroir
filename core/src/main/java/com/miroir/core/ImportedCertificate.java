package com.miroir.core;

import java.util.Date;
import java.util.List;

/** What the app shows about the certificate the user imported for HTTPS. */
public final class ImportedCertificate {
    public final String alias;
    public final String subject;
    public final Date notAfter;
    /** The DNS names and addresses it covers */
    public final List<String> names;

    public ImportedCertificate(String alias, String subject, Date notAfter, List<String> names) {
        this.alias = alias;
        this.subject = subject;
        this.notAfter = notAfter;
        this.names = names;
    }

    public boolean isExpired() { return notAfter.before(new Date()); }
}
