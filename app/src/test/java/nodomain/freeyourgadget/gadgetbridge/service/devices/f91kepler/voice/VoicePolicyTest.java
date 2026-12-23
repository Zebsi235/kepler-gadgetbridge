package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoicePolicy.*;

public class VoicePolicyTest implements VoicePolicy.Executor {
    private int effects;
    private boolean locked, valid = true, sim = true;
    private final EnumSet<Action> allowed = EnumSet.allOf(Action.class);

    @Override public boolean locked() { return locked; }
    @Override public boolean valid() { return valid; }
    @Override public void preflight(Plan p) {
        if (p.action() == Action.SMS && !sim) throw new Blocked("No SIM");
    }
    @Override public Outcome perform(Plan p) {
        effects++;
        return new Outcome(1, "Requested");
    }
    private List<Plan> parse(String phrase) {
        return match(phrase, .99, false, Map.of(), Map.of("mia","fake"));
    }
    @Test public void trialCannotDispatch() {
        for (Action a : Action.values()) assertEquals(4,dispatch(List.of(new Plan(a)),allowed,true,this).status());
        assertEquals(0,effects);
    }
    @Test public void lockAndRevocation() {
        locked = true;
        for (String phrase : List.of("Ring my phone", "Pause music", "battery?"))
            dispatch(parse(phrase),allowed,false,this);
        assertEquals(3,effects);
        assertThrows(Blocked.class, () -> dispatch(parse("text mia hello"),allowed,false,this));
        locked = false;
        allowed.remove(Action.SMS);
        assertThrows(Blocked.class, () -> dispatch(parse("text mia hello"),allowed,false,this));
        valid = false;
        assertThrows(Blocked.class, () -> dispatch(parse("pause"),allowed,false,this));
        assertEquals(3,effects);
    }
    @Test public void directOnlyForExactRecipient() {
        var request = parse("send a message to Mia saying On my way");
        assertEquals("On my way",request.get(0).argument());
        dispatch(request,allowed,false,this);
        assertEquals(1,effects);
        for (String phrase : List.of("do not text mia hello","text maya hello","text mia","text mia saying",
                "text mia hi and send another", "text mia and bob hello", "text mia mia hello", "tell mia hello", "never ring my phone", "call mia", "quote text mia yes"))
            assertThrows(Blocked.class, () -> parse(phrase));
        assertThrows(Blocked.class, () -> match("text mia hello", .9, false, Map.of(), Map.of("mia","fake")));
    }
    @Test public void preflightBothSteps() {
        var plans = parse("pause and text mia hello");
        sim = false;
        assertThrows(Blocked.class, () -> dispatch(plans,allowed,false,this));
        assertEquals(0,effects);
        sim = true;
        dispatch(plans,allowed,false,this);
        assertEquals(2,effects);
    }
    @Test public void phrasesAndSlots() {
        assertEquals(Action.PLAY,match("  Spiel  Musik!",1,true,Map.of(),Map.of()).get(0).action());
        assertEquals("300",parse("timer five minutes").get(0).argument());
        assertEquals("42",parse("volume forty two percent").get(0).argument());
        assertThrows(Blocked.class, () -> parse("volume 101"));
        assertThrows(Blocked.class, () -> validateAlias("Play music!",false));
        assertNull(parse("how high is mount everest"));
    }

    @Test public void restrictOnlyBuiltInCommands() {
        var basic = EnumSet.range(Action.RING,Action.BATTERY);
        var grammar = vocabulary(false,false,true,basic,Map.of());
        assertTrue(grammar.containsAll(List.of("find my phone","play music","phone battery","do not","[unk]")));
        assertFalse(grammar.contains("flashlight on"));
        assertTrue(vocabulary(false,false,true,allowed,Map.of()).isEmpty());
        assertTrue(vocabulary(false,false,false,basic,Map.of()).isEmpty());
        assertTrue(vocabulary(false,true,false,allowed,Map.of("locate",Action.RING)).isEmpty());
        assertEquals(grammar,vocabulary(false,true,false,allowed,Map.of()));
        assertTrue(vocabulary(true,true,true,basic,Map.of()).isEmpty());
        assertThrows(Blocked.class, () -> parse("[unk] play music"));
    }
}
