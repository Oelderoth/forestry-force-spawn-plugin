package xyz.oelderoth.runelite.forestry.service;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Set;
import lombok.Getter;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import java.time.Instant;
import java.util.HashSet;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.client.events.ConfigChanged;
import xyz.oelderoth.runelite.forestry.ForestryPluginConfig;
import xyz.oelderoth.runelite.forestry.domain.ObjectPosition;
import xyz.oelderoth.runelite.forestry.domain.TreeType;
import xyz.oelderoth.runelite.forestry.domain.WoodcuttingState;
import xyz.oelderoth.runelite.forestry.domain.TreeTimer;
import xyz.oelderoth.runelite.forestry.ui.CurrentTreePanel;

@Singleton
public class ForceSpawnService
{
	public static final int MIN_TICK_COUNT = 4;

	@Inject
	private Client client;

	@Inject
	private EventBus eventBus;

	@Inject
	private CurrentTreePanel currentTreePanel;

	@Inject
	private ForestryPluginConfig config;

	@Inject
	private WoodcuttingService woodcuttingService;

	@Getter
	// The side panel reads and sorts this from its own thread
	private final List<TreeTimer> treeTimers = new CopyOnWriteArrayList<>();

	// Timers on this world whose tree wasn't standing last tick
	private Set<TreeTimer> missingLastTick = new HashSet<>();

	// The chop that was last given a timer, so one hop or logout can't add it twice (or to the world hopped to)
	private WoodcuttingState lastTracked = null;

	public void enable()
	{
		eventBus.register(this);
		woodcuttingService.registerTreeCutDownListener(this::removeTimer);
	}

	public void disable()
	{
		eventBus.unregister(this);
		woodcuttingService.unregisterTreeCutDownListener(this::removeTimer);
	}

	@Subscribe
	private void onConfigChanged(ConfigChanged e) {
		if (e.getGroup().equals(ForestryPluginConfig.CONFIG_GROUP) && e.getKey().startsWith("track"))
			treeTimers.removeIf(it -> !isTreeTypeEnabled(it.getTreeType()));
	}

	@Subscribe
	private void onGameStateChanged(GameStateChanged e)
	{
		currentTreePanel.update();

		var wcState = woodcuttingService.getWoodcuttingState();

		if (wcState == null || !wcState.isForestryEligible() || !isTreeTypeEnabled(wcState.getTreeType()))
			return;
		if (e.getGameState() != GameState.HOPPING && e.getGameState() != GameState.LOGIN_SCREEN)
			return;
		if ((client.getTickCount() - wcState.getStartTick()) < ForceSpawnService.MIN_TICK_COUNT)
			return;
		if (wcState == lastTracked)
			return;

		lastTracked = wcState;
		track(treeTimers, new TreeTimer(new ObjectPosition(wcState.getGameObject()), wcState.getTreeType(), wcState.getStartTimeMs(), client.getWorld()));
	}

	@Subscribe
	private void onGameTick(GameTick gameTick)
	{
		currentTreePanel.update();
		removeFelledTrees();

		if (config.removeTimersAfter() > 0) {
			var now = Instant.now().toEpochMilli();
			treeTimers.removeIf(timer -> (now - timer.getStartTimeMs() - timer.getTreeType().getDespawnDurationMs()) > (config.removeTimersAfter() * 60000L));
		}
	}

	public boolean isTreeTypeEnabled(TreeType treeType) {
		switch (treeType) {
			case Oak:
				return config.trackOakTree();
			case Willow:
				return config.trackWillowTree();
			case Teak:
				return config.trackTeakTree();
			case Maple:
				return config.trackMapleTree();
			case Mahogany:
				return config.trackMahoganyTree();
			case ArcticPine:
				return config.trackArcticPineTree();
			case Yew:
				return config.trackYewTree();
			case Magic:
				return config.trackMagicTree();
			case Camphor:
				return config.trackCamphorTree();
			case Ironwood:
				return config.trackIronwoodTree();
			case Rosewood:
				return config.trackRosewoodTree();
			default:
				return false;
		}
	}

	/** Adds a timer in place of any older one for the same tree on the same world. */
	public static void track(List<TreeTimer> timers, TreeTimer timer) {
		timers.removeIf(it -> it.getWorld() == timer.getWorld() && it.getTree().equals(timer.getTree()));
		timers.add(timer);
	}

	/**
	 * A tree that fell while you were on another world, or on the tick you hopped, never fires the cut down event here.
	 * Its timer is over once you can see the tree isn't standing, for two ticks in case the scene is still loading.
	 */
	private void removeFelledTrees() {
		var missing = new HashSet<TreeTimer>();
		for (var timer : treeTimers) {
			if (timer.getWorld() == client.getWorld() && woodcuttingService.isTreeGone(timer.getTree()))
				missing.add(timer);
		}
		treeTimers.removeAll(felled(missingLastTick, missing));
		missingLastTick = missing;
	}

	/** The timers whose tree was missing on both ticks. */
	public static Set<TreeTimer> felled(Set<TreeTimer> lastTick, Set<TreeTimer> thisTick) {
		var both = new HashSet<>(lastTick);
		both.retainAll(thisTick);
		return both;
	}

	private void removeTimer(GameObject gameObject) {
		treeTimers.removeIf(timer -> timer.getWorld() == client.getWorld() && timer.getTree().matches(gameObject));
	}
}