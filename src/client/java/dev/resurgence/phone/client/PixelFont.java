package dev.resurgence.phone.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.Graphics2D;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/** Reads the game's bitmap font, so the phone follows the active resource pack and knows accented letters. */
final class PixelFont {
	private record Glyph(int width, int top, int[] runs) {}

	private final Map<Integer, Glyph> glyphs = new HashMap<>();

	PixelFont() {
		try (InputStream in = open(Identifier.withDefaultNamespace("font/include/default.json"))) {
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			for (JsonElement e : root.getAsJsonArray("providers")) {
				JsonObject o = e.getAsJsonObject();
				if ("bitmap".equals(o.get("type").getAsString())) sheet(o);
			}
		} catch (Exception e) {
			ResurgencePhone.LOG.error("Cannot read the game font", e);
		}
	}

	private static InputStream open(Identifier id) throws java.io.IOException {
		return Minecraft.getInstance().getResourceManager().open(id);
	}

	private void sheet(JsonObject o) throws java.io.IOException {
		Identifier file = Identifier.parse(o.get("file").getAsString());
		int ascent = o.get("ascent").getAsInt();
		int height = o.has("height") ? o.get("height").getAsInt() : 8;
		List<int[]> rows = new ArrayList<>();
		for (JsonElement r : o.getAsJsonArray("chars")) rows.add(r.getAsString().codePoints().toArray());
		try (InputStream in = open(file.withPrefix("textures/")); NativeImage img = NativeImage.read(in)) {
			int cw = img.getWidth() / rows.getFirst().length, ch = img.getHeight() / rows.size();
			int step = Math.max(1, ch / height); // packs may use larger sheets
			for (int r = 0; r < rows.size(); r++) {
				int[] row = rows.get(r);
				for (int c = 0; c < row.length; c++) {
					if (row[c] == 0 || row[c] == ' ' || glyphs.containsKey(row[c])) continue;
					List<Integer> runs = new ArrayList<>();
					int width = 0;
					for (int y = 0; y < ch / step; y++) {
						int start = -1;
						for (int x = 0; x <= cw / step; x++) {
							boolean on = x < cw / step && (img.getPixel(c * cw + x * step, r * ch + y * step) >>> 24) > 100;
							if (on && start < 0) start = x;
							if (!on && start >= 0) {
								runs.add(start);
								runs.add(y);
								runs.add(x - start);
								width = Math.max(width, x);
								start = -1;
							}
						}
					}
					glyphs.put(row[c], new Glyph(width + 1, 7 - ascent, runs.stream().mapToInt(Integer::intValue).toArray()));
				}
			}
		}
	}

	private int advance(int cp) {
		Glyph g = glyphs.get(cp);
		return cp == ' ' ? 4 : g == null ? 6 : g.width;
	}

	/** Width in font pixels. */
	int width(String s) {
		return s.codePoints().map(this::advance).sum();
	}

	/** Draws at canvas pixels; px is the size of one font pixel. */
	void draw(Graphics2D g, String s, int x, int y, int px) {
		for (int cp : s.codePoints().toArray()) {
			Glyph gl = glyphs.get(cp);
			if (gl != null) {
				for (int i = 0; i < gl.runs.length; i += 3) {
					g.fillRect(x + gl.runs[i] * px, y + (gl.runs[i + 1] + gl.top) * px, gl.runs[i + 2] * px, px);
				}
			} else if (cp != ' ') {
				g.drawRect(x, y, 5 * px, 7 * px);
			}
			x += advance(cp) * px;
		}
	}
}
