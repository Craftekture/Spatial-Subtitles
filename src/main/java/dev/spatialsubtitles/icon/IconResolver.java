package dev.spatialsubtitles.icon;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.block.Block;

public final class IconResolver {
	// Vanilla only has a real "head" item for this handful of mobs; a mob's own head reads far
	// clearer at a glance than its spawn egg, so prefer it when one exists.
	private static final Map<String, Item> MOB_HEADS = Map.of(
		"zombie", Items.ZOMBIE_HEAD,
		"skeleton", Items.SKELETON_SKULL,
		"wither_skeleton", Items.WITHER_SKELETON_SKULL,
		"creeper", Items.CREEPER_HEAD,
		"piglin", Items.PIGLIN_HEAD,
		"ender_dragon", Items.DRAGON_HEAD,
		"player", Items.PLAYER_HEAD
	);

	// Vehicle-type entities (minecarts, boats...) aren't spawnable mobs, so they have no spawn
	// egg at all - without this, they'd silently fall back to the category icon.
	private static final Map<String, Item> ENTITY_ITEM_OVERRIDES = Map.of(
		"minecart", Items.MINECART,
		"chest_minecart", Items.CHEST_MINECART,
		"furnace_minecart", Items.FURNACE_MINECART,
		"tnt_minecart", Items.TNT_MINECART,
		"hopper_minecart", Items.HOPPER_MINECART,
		"command_block_minecart", Items.COMMAND_BLOCK_MINECART
	);

	// Some sound families aren't tied to a real entity type at all - "fish" is shared by every
	// fish species' swim/flop sounds, so it never matches the entity registry on its own. Point
	// these at a representative species instead of falling back to the category icon.
	private static final Map<String, String> ENTITY_FAMILY_ALIASES = Map.of(
		"fish", "cod",
		// The sound path uses "puffer_fish" (with underscore) but the entity registry id is
		// "pufferfish" (without), so the direct/trimmed match never hits on its own.
		"puffer_fish", "pufferfish"
	);

	// Footstep sounds are frequently generic block-material sounds (e.g. a villager or snow golem
	// walking on grass), not species-specific ones. Those material names describe a SoundType
	// shared by many blocks and aren't themselves valid block ids (there is no block literally
	// called "grass" or "wood"), so they'd otherwise always miss the registry and fall back to the
	// plain category icon. Point the common ones at a representative real block instead.
	private static final Map<String, String> BLOCK_SOUND_TYPE_ALIASES = Map.of(
		"grass", "short_grass",
		"wood", "oak_planks",
		"nether_wood", "crimson_planks",
		"bamboo_wood", "bamboo_planks",
		"wool", "white_wool",
		"stem", "warped_stem",
		"fungus", "warped_fungus",
		"metal", "iron_block",
		"copper", "copper_block"
	);

	// "entity.generic.*" sounds aren't tied to any species at all - literally any entity can
	// trigger them (a splash can come from a fish, a zombie, or the player) - so picking a
	// specific mob would be misleading. Use a vanilla HUD sprite instead of an item for these.
	private static final Map<String, Identifier> GENERIC_ACTION_SPRITES = Map.of(
		"splash", Identifier.fromNamespaceAndPath("minecraft", "hud/air_bursting")
	);

	private IconResolver() {
	}

	/**
	 * Some sounds are better represented by a vanilla HUD sprite (e.g. the bursting air bubble
	 * for a splash) than by an item icon. Checked separately since sprites and items render
	 * through different APIs.
	 */
	public static Optional<Identifier> resolveSprite(Identifier soundId) {
		String[] parts = soundId.getPath().split("\\.");
		if (parts.length >= 3 && "entity".equals(parts[0]) && "generic".equals(parts[1])) {
			return Optional.ofNullable(GENERIC_ACTION_SPRITES.get(parts[2]));
		}
		return Optional.empty();
	}

	/**
	 * The entity type a sound most likely came from, if any - used to search for a live nearby
	 * entity of that species so its actual model/skin can be cropped into a 2D head icon instead
	 * of always falling back to an item.
	 */
	public static Optional<EntityType<?>> resolveEntityType(Identifier soundId) {
		String[] parts = soundId.getPath().split("\\.");
		if (parts.length >= 2 && "entity".equals(parts[0])) {
			return resolveEntityId(soundId.getNamespace(), parts[1]).flatMap(BuiltInRegistries.ENTITY_TYPE::getOptional);
		}
		return Optional.empty();
	}

	public static ItemStack resolve(Identifier soundId, SoundSource category) {
		String[] parts = soundId.getPath().split("\\.");
		if (parts.length >= 2) {
			String namespace = soundId.getNamespace();

			Optional<ItemStack> resolved = switch (parts[0]) {
				case "entity" -> resolveEntity(namespace, parts[1]);
				case "block" -> resolveBlock(namespace, parts[1]);
				default -> Optional.empty();
			};

			if (resolved.isPresent()) {
				return resolved.get();
			}
		}

		return fallbackForCategory(category);
	}

	private static Optional<Identifier> resolveEntityId(String namespace, String path) {
		Optional<Identifier> entityId = bestMatchingId(namespace, path, BuiltInRegistries.ENTITY_TYPE::containsKey);
		if (entityId.isEmpty() && ENTITY_FAMILY_ALIASES.containsKey(path)) {
			entityId = bestMatchingId(namespace, ENTITY_FAMILY_ALIASES.get(path), BuiltInRegistries.ENTITY_TYPE::containsKey);
		}
		return entityId;
	}

	private static Optional<ItemStack> resolveEntity(String namespace, String path) {
		Optional<Identifier> entityId = resolveEntityId(namespace, path);

		Optional<ItemStack> head = entityId
			.map(Identifier::getPath)
			.map(MOB_HEADS::get)
			.map(ItemStack::new);
		if (head.isPresent()) {
			return head;
		}

		Optional<ItemStack> override = entityId
			.map(Identifier::getPath)
			.map(ENTITY_ITEM_OVERRIDES::get)
			.map(ItemStack::new);
		if (override.isPresent()) {
			return override;
		}

		return entityId
			.flatMap(BuiltInRegistries.ENTITY_TYPE::getOptional)
			.flatMap(SpawnEggItem::byId)
			.map(Holder::value)
			.map(ItemStack::new);
	}

	private static Optional<ItemStack> resolveBlock(String namespace, String path) {
		Optional<Identifier> blockId = bestMatchingId(namespace, path, BuiltInRegistries.BLOCK::containsKey);
		if (blockId.isEmpty() && BLOCK_SOUND_TYPE_ALIASES.containsKey(path)) {
			blockId = bestMatchingId(namespace, BLOCK_SOUND_TYPE_ALIASES.get(path), BuiltInRegistries.BLOCK::containsKey);
		}

		return blockId
			.flatMap(BuiltInRegistries.BLOCK::getOptional)
			.map(Block::asItem)
			.filter(item -> item != Items.AIR)
			.map(ItemStack::new);
	}

	/**
	 * Many sound events use a mood/variant naming scheme that isn't a registry id at all
	 * (e.g. "cow_moody", "baby_wolf", "chicken_picky" are all just "cow"/"wolf"/"chicken" sounds).
	 * When the full path isn't a registered id, try dropping tokens from either end, longest
	 * match first, until something in the registry matches.
	 */
	private static Optional<Identifier> bestMatchingId(String namespace, String path, Predicate<Identifier> exists) {
		Identifier direct = Identifier.fromNamespaceAndPath(namespace, path);
		if (exists.test(direct)) {
			return Optional.of(direct);
		}

		String[] tokens = path.split("_");
		for (int length = tokens.length - 1; length >= 1; length--) {
			for (int start = 0; start + length <= tokens.length; start++) {
				String joined = String.join("_", Arrays.copyOfRange(tokens, start, start + length));
				Identifier candidate = Identifier.fromNamespaceAndPath(namespace, joined);
				if (exists.test(candidate)) {
					return Optional.of(candidate);
				}
			}
		}

		return Optional.empty();
	}

	private static ItemStack fallbackForCategory(SoundSource category) {
		Item item = switch (category) {
			case HOSTILE -> Items.ROTTEN_FLESH;
			case NEUTRAL -> Items.WHEAT;
			case PLAYERS -> Items.PLAYER_HEAD;
			case BLOCKS -> Items.STONE;
			case AMBIENT -> Items.CLOCK;
			case WEATHER -> Items.WATER_BUCKET;
			case VOICE -> Items.NOTE_BLOCK;
			case RECORDS -> Items.JUKEBOX;
			case MUSIC, UI, MASTER -> Items.BARRIER;
		};
		return new ItemStack(item);
	}
}
