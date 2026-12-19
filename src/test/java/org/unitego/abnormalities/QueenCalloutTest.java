package org.unitego.abnormalities;

import io.netty.buffer.Unpooled;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.unitego.abnormalities.Abnormalities.Placement;
import org.unitego.abnormalities.CatalogEntities.Signature;
import org.unitego.abnormalities.QueenLines.Cue;
import org.unitego.abnormalities.QueenLines.Event;
import org.unitego.seedoflight.api.client.window.SubWindow;
import org.unitego.seedoflight.api.client.window.SubWindowOptions;
import org.unitego.seedoflight.api.client.window.SubWindowLayer;
import org.unitego.seedoflight.api.client.window.WindowRect;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QueenCalloutTest {
	@Test
	void allPoolsHaveEnoughTranslationsAndRoundTripTheirCues() {
		var buffer = Unpooled.buffer();
		try {
			assertEquals(QueenLines.POOLS.size(), Event.values().length);
			for (var event : Event.values()) {
				assertTrue(QueenLines.POOLS.get(event.key).size() >= event.count, event.key);
				var cue = new Cue(4097, event.ordinal(), true);
				Cue.CODEC.encode(buffer, cue);
				var decoded = Cue.CODEC.decode(buffer);
				assertEquals(cue, decoded);
				assertSame(event, decoded.event());
				assertFalse(buffer.isReadable());
			}
			assertNull(new Cue(1, -1, false).event());
			assertNull(new Cue(1, Event.values().length, true).event());
		} finally {
			buffer.release();
		}
	}

	@Test
	void trackingCuesRespectCooldownAndImmediateTransitions() {
		var queen = mock(AnimatedSpecimen.class, withSettings().mockMaker(MockMakers.INLINE));
		var level = mock(ServerLevel.class, withSettings().mockMaker(MockMakers.INLINE));
		when(queen.level()).thenReturn(level);
		when(queen.getId()).thenReturn(42);
		when(level.getGameTime()).thenReturn(10L);
		var lines = new QueenLines();
		try (var packets = mockStatic(PacketDistributor.class, withSettings().mockMaker(MockMakers.INLINE))) {
			lines.say(queen, Event.ENGAGE, true);
			lines.say(queen, Event.PHASE_ONE_MONOLOGUE, false);
			lines.say(queen, Event.PHASE_TWO_TRANSITION, true);
			when(level.getGameTime()).thenReturn(32L);
			lines.say(queen, Event.PHASE_TWO_ATTACK, false);
			packets.verify(() -> PacketDistributor.sendToPlayersTrackingEntity(queen, new Cue(42, Event.ENGAGE.ordinal(), true)));
			packets.verify(() -> PacketDistributor.sendToPlayersTrackingEntity(queen, new Cue(42, Event.PHASE_TWO_TRANSITION.ordinal(), true)));
			packets.verify(() -> PacketDistributor.sendToPlayersTrackingEntity(queen, new Cue(42, Event.PHASE_TWO_ATTACK.ordinal(), false)));
			packets.verifyNoMoreInteractions();
		}
	}

	@Test
	void clientVolleysExpireAndReplacedQueenReleasesItsLayer() {
		var level = mock(ClientLevel.class, withSettings().mockMaker(MockMakers.INLINE));
		var player = mock(Player.class, withSettings().mockMaker(MockMakers.INLINE));
		var queen = mock(AnimatedSpecimen.class, withSettings().mockMaker(MockMakers.INLINE));
		when(player.level()).thenReturn(level);
		when(queen.level()).thenReturn(level);
		when(queen.getId()).thenReturn(42);
		when(queen.isAlive()).thenReturn(true);
		when(level.getEntity(42)).thenReturn(queen);
		doReturn(CatalogEntities.ANIMATED.get(Signature.QUEEN).get()).when(queen).getType();
		var layer = mock(SubWindow.class);
		when(layer.isVisible()).thenReturn(true);
		var area = QueenCalloutRenderer.area(400, 240);
		when(layer.options()).thenReturn(area);
		try (var factory = mockStatic(SubWindow.class, withSettings().mockMaker(MockMakers.INLINE))) {
			factory.when(() -> SubWindow.layer(eq(100), eq(area), any(QueenCalloutPlayback.class))).thenReturn(layer);
			QueenCalloutPlayback.play(player, new Cue(42, Event.PHASE_THREE_TRANSITION.ordinal(), true));
			QueenCalloutPlayback.syncWindows(400, 240, Placement.FREE);
			factory.verify(() -> SubWindow.layer(eq(100), eq(area), any(QueenCalloutPlayback.class)));
			when(level.getGameTime()).thenReturn(109L);
			QueenCalloutPlayback.tick(level);
			verify(layer, never()).setVisible(false);
			when(level.getGameTime()).thenReturn(110L);
			QueenCalloutPlayback.tick(level);
			verify(layer).setVisible(false);
			when(level.getEntity(42)).thenReturn(null);
			QueenCalloutPlayback.tick(level);
			verify(layer).close();
		} finally {
			QueenCalloutPlayback.clear();
		}
	}

	@Test
	void accumulatedGlyphBoundsMatchClippedRectangles() {
		var random = new Random(977);
		var area = new WindowRect(-100, -60, 600, 360);
		var game = new WindowRect(0, 0, 400, 240);
		var canvas = new QueenCalloutRenderer.Canvas(area, game, 1, Placement.FREE);
		var bounds = new QueenCalloutRenderer.OverflowBounds();
		var expected = WindowRect.EMPTY;
		for (int sample = 0; sample < 10000; sample++) {
			if (sample % 7 == 0) {
				bounds.reset();
				expected = WindowRect.EMPTY;
			}
			float horizontal = random.nextFloat(-200, 600);
			float vertical = random.nextFloat(-150, 400);
			float radius = random.nextFloat(1, 180);
			var glyph = WindowRect.edges((int) Math.floor(horizontal - radius), (int) Math.floor(vertical - radius),
					(int) Math.ceil(horizontal + radius), (int) Math.ceil(vertical + radius));
			var clipped = glyph.intersect(area).outside(game);
			expected = expected.union(clipped);
			assertEquals(!clipped.empty(), bounds.include(canvas, horizontal, vertical, radius));
			assertEquals(expected, bounds.region());
		}
	}

	@Test
	void sharedTemplatesKeepIndependentCharacterAndLinePoses() {
		var mesh = new QueenCalloutRenderer.Surface(null, 4, 6);
		var glyph = new QueenCalloutRenderer.Draw(0, null, mesh, new Matrix4f(), 3, 0);
		var template = new QueenCalloutRenderer.Line(1, List.of(glyph), new Matrix4f(), 12, 8, 7, 0);
		var first = template.instantiate();
		var second = template.instantiate();
		first.pose().translation(100, 50, 0);
		first.draws().getFirst().place(first.pose(), 0.3F);
		assertSame(mesh, second.draws().getFirst().mesh());
		assertEquals(new Matrix4f(), second.pose());
		assertEquals(new Matrix4f(), second.draws().getFirst().pose());
		assertEquals(new Matrix4f(), template.pose());
		assertEquals(new Matrix4f(), glyph.pose());
	}

	@Test
	void revealAndEraseKeepOriginalGlyphIndices() {
		for (int duration : new int[]{80, 110}) {
			for (int index = 0; index < 7; index++) {
				assertEquals(new QueenCalloutMotion.Range(0, index + 1), QueenCalloutMotion.visible(7, index + 0.99, duration));
				assertEquals(new QueenCalloutMotion.Range(index, 7), QueenCalloutMotion.visible(7, duration - 7 + index, duration));
			}
			assertEquals(new QueenCalloutMotion.Range(0, 0), QueenCalloutMotion.visible(7, duration, duration));
			assertEquals(new QueenCalloutMotion.Range(0, 0), QueenCalloutMotion.visible(0, 0, duration));
			assertEquals(new QueenCalloutMotion.Range(0, 120), QueenCalloutMotion.visible(120, duration / 2.0, duration));
		}
	}

	@Test
	void rareInteriorAndBothSidesOfTheWindowEdge() {
		var random = new Random(1461);
		int interior = 0;
		int center = 0;
		int outside = 0;
		for (int sample = 0; sample < 10000; sample++) {
			var motion = QueenCalloutMotion.create(random, random.nextDouble(Math.TAU), 1, 8);
			double radius = Math.hypot(motion.horizontal(), motion.vertical());
			assertTrue(radius <= 1.25);
			if (Math.abs(motion.horizontal()) > 1 || Math.abs(motion.vertical()) > 1) outside++;
			if (radius < 0.75) interior++;
			if (radius < 0.15) center++;
		}
		assertTrue(interior > 240 && interior < 360, "interior=" + interior);
		assertTrue(center > 0 && center < 35, "center=" + center);
		assertTrue(outside > 1000 && outside < 5000, "outside=" + outside);
	}

	@Test
	void rotationNeverEntersVerticalCone() {
		var random = new Random(890);
		for (int stage = 1; stage <= 3; stage++) {
			for (int sample = 0; sample < 128; sample++) {
				var motion = QueenCalloutMotion.create(random, 0, stage, 8);
				assertEquals(new int[]{0, 40, 28, 16}[stage], motion.period());
				assertEquals(new int[]{0, 3, 6, 10}[stage], motion.amplitude());
				assertEquals(motion.glyphRotation(0, 4), motion.glyphRotation(motion.period(), 4), 0.00001);
				for (double age = 0; age < motion.period(); age += 0.25) {
					assertTrue(Math.abs(motion.baseline() + motion.glyphRotation(age, sample)) <= Math.PI / 4 + 1e-6);
				}
			}
		}
	}

	@Test
	void eachLineKeepsItsSpawnHeightAcrossDistanceAndGuiScaleChanges() {
		var random = new Random(22);
		var near = QueenCalloutMotion.create(random, 0, 1, 0);
		var middle = QueenCalloutMotion.create(random, 0, 1, 32);
		var far = QueenCalloutMotion.create(random, 0, 1, 1024);
		for (int scale = 1; scale <= 5; scale++) {
			assertEquals(8 * scale, near.height(scale));
			assertEquals(8 * scale, QueenCalloutMotion.create(random, 0, 1, 8).height(scale));
			assertEquals(7 * scale, QueenCalloutMotion.create(random, 0, 1, 16).height(scale));
			assertEquals(5 * scale, middle.height(scale));
			assertEquals(3 * scale, QueenCalloutMotion.create(random, 0, 1, 48).height(scale));
			assertEquals(2 * scale, QueenCalloutMotion.create(random, 0, 1, 64).height(scale));
			assertEquals(2 * scale, far.height(scale));
		}
	}

	@Test
	void eachGlyphSwingsAroundItsOwnPivotOnAFixedBaseline() {
		var game = new WindowRect(0, 0, 1920, 1080);
		var canvas = new QueenCalloutRenderer.Canvas(game, game, 3, Placement.FREE);
		var motion = new QueenCalloutMotion(0.8, 0.1, 10, 0, 6, 28, 8);
		var pose = new Matrix4f();
		var mesh = new QueenCalloutRenderer.Surface(null, 4, 6);
		var first = new QueenCalloutRenderer.Draw(0, null, mesh, new Matrix4f(), -4, 0);
		var second = new QueenCalloutRenderer.Draw(1, null, mesh, new Matrix4f(), 4, 0);
		var line = new QueenCalloutRenderer.Line(2, List.of(first, second), pose, 12, 8, 7, 0);
		try (var renderer = new QueenCalloutRenderer()) {
			for (double age : new double[]{0, 7, 40, 75, 79.5}) {
				renderer.add(canvas, line, motion, age, 80);
				assertEquals(1728, pose.m30(), 0.0001);
				assertEquals(594, pose.m31(), 0.0001);
				assertEquals(24, 12 * Math.hypot(pose.m10(), pose.m11()), 0.0001);
				assertEquals(motion.baseline(), Math.atan2(pose.m01(), pose.m00()), 0.0001);
				var range = QueenCalloutMotion.visible(2, age, 80);
				for (int index = range.first(); index < range.end(); index++) {
					var draw = line.draws().get(index);
					var expected = pose.transformPosition(draw.glyphX(), draw.glyphY(), 0, new Vector3f());
					var actual = draw.pose().transformPosition(mesh.centerX(), mesh.centerY(), 0, new Vector3f());
					assertEquals(0, expected.distance(actual), 0.0002);
					assertEquals(motion.baseline() + motion.glyphRotation(age, index),
							Math.atan2(draw.pose().m01(), draw.pose().m00()), 0.0001);
				}
				if (age == 7) assertNotEquals(first.pose().m01(), second.pose().m01());
			}
		}
	}

	@Test
	void freePlacementKeepsAnchorAndScaleEvenWhenNoGlyphFits() {
		var game = new WindowRect(0, 0, 800, 480);
		var work = new WindowRect(-400, -200, 1600, 880);
		var clipped = new WindowRect(-10, 0, 815, 480);
		var pose = new Matrix4f();
		var line = new QueenCalloutRenderer.Line(200, List.of(), pose, 8, 900, 5, 0);
		for (var area : List.of(work, clipped, game)) {
			for (int sign : new int[]{-1, 1}) {
				var canvas = new QueenCalloutRenderer.Canvas(area, game, 2, Placement.FREE);
				line.place(canvas, new QueenCalloutMotion(sign * 1.25, 0, 30, 0, 6, 28, 8));
				assertEquals(400 + sign * 500, pose.m30(), 0.0001);
				assertEquals(2, Math.hypot(pose.m00(), pose.m01()), 0.0001);
				line.place(canvas, new QueenCalloutMotion(0, sign * 1.25, 0, 0, 6, 28, 8));
				assertEquals(240 + sign * 300, pose.m31(), 0.0001);
				assertEquals(2, pose.m00(), 0.0001);
			}
		}
	}

	@Test
	void entireLineCanBeOutsideAndReappearWithoutRepositioning() {
		var game = new WindowRect(0, 0, 800, 480);
		var work = new WindowRect(-400, -200, 1600, 880);
		var motion = new QueenCalloutMotion(-1.25, 0, 0, 0, 6, 28, 8);
		var mesh = new QueenCalloutRenderer.Surface(null, 4, 4);
		var glyph = new QueenCalloutRenderer.Draw(0, null, mesh, new Matrix4f(), 0, 0);
		var line = new QueenCalloutRenderer.Line(1, List.of(glyph), new Matrix4f(), 8, 4, 6, 0);
		try (var renderer = new QueenCalloutRenderer()) {
			for (var area : List.of(work, game, work)) {
				renderer.reset();
				renderer.add(new QueenCalloutRenderer.Canvas(area, game, 2, Placement.FREE), line, motion, 5, 80);
				assertEquals(-100, line.pose().m30(), 0.0001);
				assertEquals(area.equals(game) ? WindowRect.EMPTY : new WindowRect(-113, 227, 26, 26), renderer.overflow());
			}
		}
	}

	@Test
	void fitPlacementKeepsOriginalNativeAndFullscreenLimits() {
		var area = QueenCalloutRenderer.area(400, 240);
		assertEquals(SubWindowOptions.gui(-100, -60, 600, 360), area);
		var game = new WindowRect(0, 0, 800, 480);
		var expanded = new QueenCalloutRenderer.Canvas(new WindowRect(-200, -120, 1200, 720), game, 2, Placement.FIT);
		var fullscreen = new QueenCalloutRenderer.Canvas(game, game, 2, Placement.FIT);
		var pose = new Matrix4f();
		var line = new QueenCalloutRenderer.Line(20, List.of(), pose, 8, 50, 5, 0);
		for (int sign : new int[]{-1, 1}) {
			var motion = new QueenCalloutMotion(sign * 1.25, 0, 0, 0, 6, 28, 8);
			line.place(expanded, motion);
			float distance = (pose.m30() - 400) * sign;
			assertTrue(distance > 400 && distance < 500);
			assertTrue(distance + 100 <= 600);
			line.place(fullscreen, motion);
			assertTrue(Math.abs(pose.m30() - 400) + 100 <= 400);
			assertEquals(2, pose.m00(), 0.0001);
		}
	}

	@Test
	void eachOwnerReusesOneLayerAcrossVolleysAndResizes() {
		var area = SubWindowOptions.desktop(-1280, 20, 1280, 720);
		var resized = area.at(0, 0).sized(1920, 1080);
		var first = mock(SubWindow.class);
		var second = mock(SubWindow.class);
		when(first.options()).thenReturn(area);
		when(first.isVisible()).thenReturn(true);
		var firstText = mock(SubWindowLayer.class);
		var secondText = mock(SubWindowLayer.class);
		try (var factory = mockStatic(SubWindow.class, withSettings().mockMaker(MockMakers.INLINE));
		     var firstOwner = new QueenCalloutRenderer(); var secondOwner = new QueenCalloutRenderer()) {
			factory.when(() -> SubWindow.layer(100, area, firstText)).thenReturn(first);
			factory.when(() -> SubWindow.layer(100, area, secondText)).thenReturn(second);
			for (int frame = 0; frame < 100; frame++) {
				firstOwner.show(area, firstText);
				secondOwner.show(area, secondText);
			}
			firstOwner.hide();
			verify(first).setVisible(false);
			when(first.isVisible()).thenReturn(false);
			firstOwner.show(resized, firstText);
			verify(first).configure(resized);
			verify(first).setVisible(true);
			factory.verify(() -> SubWindow.layer(100, area, firstText), times(1));
			factory.verify(() -> SubWindow.layer(100, area, secondText), times(1));
			factory.verifyNoMoreInteractions();
		}
		verify(first).close();
		verify(second).close();
	}
}
