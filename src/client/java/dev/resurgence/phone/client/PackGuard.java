package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * Awerial's Pack Editor sometimes writes its pack anew at the start, while the game is reading it, and then sees no need to load it again:
 * golden apples and pearls stay without a model. When that has happened the packs are loaded once more.
 */
final class PackGuard {
	private PackGuard() {}

	private static final long START = System.currentTimeMillis();
	private static boolean done = !FabricLoader.getInstance().isModLoaded("awerialspackeditor");

	static void tick(Minecraft mc) {
		if (done || !mc.isGameLoadFinished()) return;
		long written = written(mc.getResourcePackDirectory().resolve("AwerialsPackEditor"));
		if (System.currentTimeMillis() - written < 1000) return; // perhaps still writing
		done = true;
		if (written < START) return;
		ResurgencePhone.LOG.info("Awerial's pack was written while the game was loading it: loading it again");
		mc.reloadResourcePacks();
	}

	/** When the last file of the pack was written; 0 without a pack. */
	private static long written(Path pack) {
		if (!Files.isDirectory(pack)) return 0;
		try (Stream<Path> files = Files.walk(pack)) {
			return files.mapToLong(f -> f.toFile().lastModified()).max().orElse(0);
		} catch (IOException | java.io.UncheckedIOException e) {
			return System.currentTimeMillis(); // files that come and go: look again at the next tick
		}
	}
}
