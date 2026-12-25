package dev.resurgence.phone.client;

import net.minecraft.resources.Identifier;

/** The phones to choose from: the screen is the same for all, the body around it changes. */
final class Phones {
	private Phones() {}

	/** What the front camera looks like. */
	enum Cut { HOLE, DOT, ISLAND, NOTCH }

	/** Size of the whole phone, and roundness of the glass in units of the screen. */
	record Model(String key, String name, float size, double corner, Cut cut, boolean fold, int backColor, int frameColor) {
		/** Texture of the body, without its folder. */
		String body() {
			return key.isEmpty() ? "item/body" : "item/body_" + key;
		}

		/** The plain one is light grey, to be tinted. */
		Identifier texture(boolean plain) {
			return dev.resurgence.phone.ResurgencePhone.id("textures/" + body() + (plain ? "_plain" : "") + ".png");
		}

		/** The chosen colour, or for 0 the one this model is born with. */
		int back(int chosen) {
			return chosen != 0 ? chosen : backColor;
		}

		int frame(int chosen) {
			return chosen != 0 ? chosen : frameColor;
		}
	}

	static final Model[] ALL = {
			new Model("", "Resurgence Phone", 1, 13, Cut.HOLE, false, 0x343844, 0x6A6E7A),
			new Model("duo", "iPhone Duo", 1, 8, Cut.DOT, true, 0x27314F, 0xC9CDD6),
			new Model("fold", "Galaxy Z Fold7", 1, 5, Cut.DOT, true, 0x2F4270, 0x9AA6C4),
			new Model("mini", "iPhone 13 mini", 0.86F, 13, Cut.NOTCH, false, 0x3A6D8C, 0x5E8BA8),
			new Model("ultra", "Galaxy S26 Ultra", 1.02F, 7, Cut.DOT, false, 0x5B5287, 0x8C84AE),
			new Model("promax", "iPhone 18 Pro Max", 1.02F, 15, Cut.ISLAND, false, 0x6A2335, 0x7A2C3E)};

	/** Colours for the back and the frame; the first is the one of the model. */
	static final int[] COLORS = {0, 0xF1F1EE, 0x9A9CA5, 0x24262C, 0xD8342F, 0xF07A22, 0xF2C230, 0x3FA652, 0x1FA8A0, 0x2F7BEA, 0x7A4FE0, 0xF08BB8, 0xD8B26A, 0x7B4A2D, 0x7E1F3A, 0x1C2B57};

	static Model now() {
		return of(Store.settings.model);
	}

	/** The first one for a name that is not known: it may come from a friend with a newer version. */
	static Model of(String key) {
		for (Model m : ALL) if (m.key.equals(key)) return m;
		return ALL[0];
	}

	/** The front camera, drawn over everything. */
	static void cut(Ui ui) {
		switch (now().cut) {
			case HOLE -> ui.top(76.9, 4.9, 6.2, 6.2, 3.1, 0xFF000000);
			case DOT -> ui.top(77.7, 5.3, 4.6, 4.6, 2.3, 0xFF000000);
			case ISLAND -> ui.top(68, 4, 24, 8, 4, 0xFF000000);
			case NOTCH -> {
				ui.top(56, 0, 48, 5, 0, 0xFF080809);
				ui.top(56, -4, 48, 14, 5, 0xFF080809);
				ui.top(92.4, 3.4, 3.2, 3.2, 1.6, 0xFF1B2333);
			}
		}
	}
}
