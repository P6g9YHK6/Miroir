package com.miroir.core;

/** Who may watch: the targets that declare it ({@link Target#throughAccess}) ask it first. */
public interface Access extends Module {
    /** What else it does, on the map: "lockout, HTTPS". */
    String note();
}
