package com.tranquoc.swiftmap.core;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.jspecify.annotations.Nullable;

// Công trình trong phần bản đồ đã khám phá của một chiều không gian, chỉ có ở chơi đơn (máy chủ không gửi thông tin này).
// Không đọc hết mọi chunk: luật sinh thế giới cho biết chunk nào CÓ THỂ có công trình, chỉ mở đúng những chunk đó ra xem.
public final class Structures {
	public record Found(Identifier id, int x, int z, boolean buried) {}

	// Quá nhiều hoặc quá vụn, hiện ra chỉ rối.
	private static final List<String> SKIPPED = List.of("mineshaft", "buried_treasure", "fossil");
	private static final Set<GenerationStep.Decoration> BURIED = Set.of(GenerationStep.Decoration.UNDERGROUND_STRUCTURES,
			GenerationStep.Decoration.STRONGHOLDS, GenerationStep.Decoration.UNDERGROUND_DECORATION);
	private static final ExecutorService FINDER = Executors.newSingleThreadExecutor(work -> {
		Thread thread = new Thread(work, "Swift Map structures");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});

	private final ServerLevel level;
	private final Map<Long, List<Found>> chunks = new ConcurrentHashMap<>();
	private volatile List<Found> found = List.of();
	private volatile int round;
	// Chỉ luồng tìm được đụng: luật đặt của các công trình cần tìm, và các vùng đã xem trọn vẹn.
	private @Nullable List<StructurePlacement> rules;
	private final Set<Long> complete = new HashSet<>();

	public Structures(ServerLevel level) {
		this.level = level;
	}

	public ServerLevel level() {
		return level;
	}

	// Danh sách tới lúc này; dài dần trong khi tìm.
	public List<Found> found() {
		return found;
	}

	public void stop() {
		round++;
	}

	// Tìm từ vùng gần (blockX, blockZ) ra xa. Chunk đã xem rồi thì không xem lại.
	public void search(MapWorker worker, int blockX, int blockZ) {
		int mine = ++round;
		FINDER.execute(() -> {
			try {
				List<Long> regions = new ArrayList<>();
				for (long region : worker.regions().get(10, TimeUnit.SECONDS)) {
					regions.add(region);
				}
				regions.sort(java.util.Comparator.comparingLong(region -> {
					long dx = ChunkPos.getX(region) * 512L + 256 - blockX;
					long dz = ChunkPos.getZ(region) * 512L + 256 - blockZ;
					return dx * dx + dz * dz;
				}));
				for (long region : regions) {
					if (mine != round) {
						return;
					}
					if (complete.contains(region)) {
						continue;
					}
					BitSet known = worker.knownChunks(ChunkPos.getX(region), ChunkPos.getZ(region)).get(10, TimeUnit.SECONDS);
					if (look(ChunkPos.getX(region) * 32, ChunkPos.getZ(region) * 32, known, mine) && known.cardinality() == 1024) {
						complete.add(region);
					}
				}
			} catch (InterruptedException stopped) {
				Thread.currentThread().interrupt();
			} catch (Exception problem) {
				MapWorker.LOGGER.warn("Cannot look for structures", problem);
			}
		});
	}

	// Trả về false nếu còn chunk chưa xem được.
	private boolean look(int fromX, int fromZ, BitSet known, int mine) throws Exception {
		List<ChunkPos> open = new ArrayList<>();
		for (int i = known.nextSetBit(0); i >= 0; i = known.nextSetBit(i + 1)) {
			ChunkPos pos = new ChunkPos(fromX + (i & 31), fromZ + (i >> 5));
			if (!chunks.containsKey(key(pos)) && possible(pos)) {
				open.add(pos);
			}
		}
		if (open.isEmpty()) {
			return true;
		}
		// Chunk đang mở có thể chưa kịp lưu: hỏi luồng máy chủ. Còn lại đọc từ tệp.
		boolean any = false;
		boolean all = true;
		for (int i = 0; i < open.size(); i += 32) {
			List<ChunkPos> some = open.subList(i, Math.min(open.size(), i + 32));
			Map<Long, List<Found>> live = level.getServer().submit(() -> {
				Map<Long, List<Found>> answer = new java.util.HashMap<>();
				for (ChunkPos pos : some) {
					LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
					if (chunk != null) {
						answer.put(key(pos), started(chunk, pos));
					}
				}
				return answer;
			}).get(30, TimeUnit.SECONDS);
			for (ChunkPos pos : some) {
				if (mine != round) {
					return false;
				}
				List<Found> here = live.get(key(pos));
				if (here == null) {
					here = level.getChunkSource().chunkMap.read(pos).get(10, TimeUnit.SECONDS).map(tag -> saved(tag, pos)).orElse(null);
				}
				all &= here != null;
				if (here != null) {
					chunks.put(key(pos), here);
					any |= !here.isEmpty();
				}
			}
		}
		if (any) {
			found = chunks.values().stream().flatMap(List::stream).toList();
		}
		return all;
	}

	private boolean possible(ChunkPos pos) {
		ChunkGeneratorStructureState state = level.getChunkSource().getGeneratorState();
		if (rules == null) {
			rules = state.possibleStructureSets().stream().map(Holder::value)
					.filter(set -> set.structures().stream().anyMatch(entry -> entry.structure().unwrapKey().filter(key -> wanted(key.identifier())).isPresent()))
					.map(StructureSet::placement).toList();
		}
		for (StructurePlacement rule : rules) {
			if (rule.isStructureChunk(state, pos.x(), pos.z())) {
				return true;
			}
		}
		return false;
	}

	private List<Found> started(LevelChunk chunk, ChunkPos pos) {
		Registry<Structure> names = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		List<Found> here = new ArrayList<>();
		for (Map.Entry<Structure, StructureStart> entry : chunk.getAllStarts().entrySet()) {
			Identifier id = names.getKey(entry.getKey());
			if (!entry.getValue().getPieces().isEmpty() && id != null) {
				add(here, id, pos);
			}
		}
		return here;
	}

	private List<Found> saved(CompoundTag tag, ChunkPos pos) {
		List<Found> here = new ArrayList<>();
		CompoundTag starts = tag.getCompoundOrEmpty("structures").getCompoundOrEmpty("starts");
		for (String key : starts.keySet()) {
			Identifier id = Identifier.tryParse(key);
			// Chỗ định sinh mà không thành: 26.3 vẫn ghi lại với id là INVALID, 26.4 thì không ghi.
			if (id != null && !starts.getCompoundOrEmpty(key).getStringOr("id", "").equals("INVALID")) {
				add(here, id, pos);
			}
		}
		return here;
	}

	private void add(List<Found> here, Identifier id, ChunkPos pos) {
		if (!wanted(id)) {
			return;
		}
		Structure structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValue(id);
		// Nether xếp cả pháo đài vào bước trang trí dưới đất, nên chỉ phân biệt nổi chìm ở nơi có trời.
		boolean buried = structure != null && !level.dimensionType().hasCeiling() && BURIED.contains(structure.step());
		here.add(new Found(id, pos.getMiddleBlockX(), pos.getMiddleBlockZ(), buried));
	}

	private static boolean wanted(Identifier id) {
		return SKIPPED.stream().noneMatch(id.getPath()::contains);
	}

	private static long key(ChunkPos pos) {
		return ChunkPos.pack(pos.x(), pos.z());
	}
}
