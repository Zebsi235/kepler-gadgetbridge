package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class VoiceTailTest {
    @Test public void speechAtStopOrAfterFinalWordIsUnsafe() {
        VoiceTail tail = new VoiceTail();
        short[] frame = new short[320];
        Arrays.fill(frame,(short)1200);
        for (int i = 0; i < 50; i++) tail.accept(frame);
        assertTrue(tail.incomplete(1,false));
        for (int i = 0; i < 5; i++) tail.accept(new short[320]);
        assertFalse(tail.incomplete(1,false));
        assertTrue(tail.incomplete(1,true));
        for (int i = 0; i < 5; i++) tail.accept(new short[320]);
        assertFalse(tail.incomplete(1,true));
        assertTrue(tail.incomplete(.6,false));
        tail.reset();
        tail.accept(new short[320]);
        assertTrue(tail.incomplete(0,false));
    }
}
