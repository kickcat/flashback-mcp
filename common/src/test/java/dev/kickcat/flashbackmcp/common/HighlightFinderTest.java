package dev.kickcat.flashbackmcp.common;

import dev.kickcat.flashbackmcp.common.plan.Trajectory;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import dev.kickcat.flashbackmcp.common.scan.HighlightFinder;
import dev.kickcat.flashbackmcp.common.scan.HighlightFinder.Highlight;
import dev.kickcat.flashbackmcp.common.scan.ReplayEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HighlightFinderTest {

    @Test
    void fightWithKillRanksAboveMining() {
        List<ReplayEvent> events = new ArrayList<>();
        // Mining from tick 0-1000: lots of low-weight block breaks.
        for (int t = 0; t < 1000; t += 20) {
            events.add(ReplayEvent.of(t, "block_break", "Miner", null, null));
        }
        // Fight around tick 5000 ending in a kill.
        for (int t = 5000; t < 5200; t += 15) {
            events.add(ReplayEvent.of(t, "player_damage", "Alice", "Bob", "player_attack"));
        }
        events.add(ReplayEvent.of(5210, "player_death", "Alice", "Bob", null));

        List<Highlight> highlights = HighlightFinder.find(events, 12000, 400, 5, null);
        assertFalse(highlights.isEmpty());
        Highlight best = highlights.get(0);
        assertTrue(best.startTick() <= 5000 && best.endTick() >= 5210, "covers the fight: " + best);
        assertEquals("fight ending in a kill", best.label());
        assertTrue(best.players().contains("Alice") && best.players().contains("Bob"));
    }

    @Test
    void detectsFallsAndFastTravel() {
        Trajectory faller = new Trajectory();
        for (int t = 0; t <= 200; t += 5) {
            faller.add(t, new Vec3(0, 100 - t * 0.5, 0), 0);
        }
        Trajectory flyer = new Trajectory();
        for (int t = 0; t <= 200; t += 5) {
            flyer.add(t, new Vec3(t * 1.5, 80, 0), 0); // 30 blocks/s
        }
        List<ReplayEvent> events = HighlightFinder.movementEvents(Map.of("Faller", faller, "Flyer", flyer));
        assertTrue(events.stream().anyMatch(e -> e.type().equals("big_fall") && e.actor().equals("Faller")));
        assertTrue(events.stream().anyMatch(e -> e.type().equals("fast_travel") && e.actor().equals("Flyer")));
    }

    @Test
    void emptyInputGivesNoHighlights() {
        assertTrue(HighlightFinder.find(List.of(), 1000, 200, 5, null).isEmpty());
    }
}
