package kinoko.world.user;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuditGodModeTest {
    @Test void holdsCurrentHpAgainstDamageOnlyWhileEnabled() {
        assertEquals(300, User.auditHp(0,300,500,true));
        assertEquals(460, User.auditHp(460,300,500,true));
        assertEquals(0, User.auditHp(0,300,500,false));
        assertEquals(500, User.auditHp(99999,300,500,false));
    }
}