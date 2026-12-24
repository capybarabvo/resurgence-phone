package dev.resurgence.phone.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Puts the new version in the place of the old one. Runs as a small program of its own after the game has closed,
 * because Windows does not let go of a jar in use; it can use nothing of the game or of the mod.
 */
public final class Swap {
	private Swap() {}

	/** Process of the game, jar in use, downloaded jar, name of the new one. */
	public static void main(String[] a) throws Exception {
		ProcessHandle.of(Long.parseLong(a[0])).ifPresent(p -> p.onExit().join());
		// another game can still be using the same folder
		for (int i = 0; i < 60; i++) {
			if (swap(Path.of(a[1]), Path.of(a[2]), Path.of(a[3]))) return;
			Thread.sleep(500);
		}
	}

	/** At every moment there is one whole version in the folder of the mods; false when nothing has changed. */
	static boolean swap(Path old, Path fresh, Path target) throws IOException {
		Path part = target.resolveSibling(target.getFileName() + ".part"), aside = old.resolveSibling(old.getFileName() + ".old");
		try {
			Files.copy(fresh, part, StandardCopyOption.REPLACE_EXISTING);
			Files.move(old, aside, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			Files.deleteIfExists(part);
			return false;
		}
		try {
			Files.move(part, target);
		} catch (IOException e) {
			Files.move(aside, old);
			Files.deleteIfExists(part);
			return false;
		}
		Files.deleteIfExists(aside);
		return true;
	}
}
