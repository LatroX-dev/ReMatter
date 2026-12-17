package dev.latrox.rematter.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.latrox.rematter.content.MachineRunState;
import org.junit.jupiter.api.Test;

class MachineBatchFieldTest {
    @Test void onlyCompleteRequestsThatFitCanBeSent() {
        int max = MachineRunState.MAX_QUEUED_BATCHES;
        for (int queued = 0; queued <= max; queued++) {
            int space = max - queued;
            for (int count : new int[]{0, 1, 64, 65, 128, 1_000, space, space + 1, max}) {
                assertEquals(count + queued <= max ? count : 0,
                        MachineBatchField.amount(Integer.toString(count), queued));
            }
        }
    }

    @Test void emptyFieldRequestsOneBatchOnlyWhenThereIsRoom() {
        int max = MachineRunState.MAX_QUEUED_BATCHES;
        for (int queued = 0; queued < max; queued++) {
            assertEquals(1, MachineBatchField.amount("", queued));
        }
        assertEquals(0, MachineBatchField.amount("", max));
        assertEquals(0, MachineBatchField.amount("", max + 1));
        assertEquals(0, MachineBatchField.amount("", -1));
    }

    @Test void invalidTextCannotBecomeATruncatedRequest() {
        for (String invalid : new String[]{"0", "00", " 1", "5 ", "2x", "1.5", "+4", "-1", "4097", "12345", "00001", "32123456789", "٢"}) {
            assertEquals(0, MachineBatchField.amount(invalid, 0), invalid);
        }
        assertEquals(0, MachineBatchField.amount("1", -1));
        assertEquals(1, MachineBatchField.amount("01", 63));
    }
}
