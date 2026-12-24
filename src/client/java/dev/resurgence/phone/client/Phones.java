package dev.resurgence.phone.client;

import net.minecraft.resources.Identifier;

/** The phones to choose from: the screen is the same for all, the body around it changes. */
final class Phones {
	private Phones() {}

	/** What the front camera looks like. */
	enum Cut { HOLE, DOT, ISLAND, NOTCH }

	/** Size of the whole phone, and roundness of the glass in units of the screen. */
	record Model(String key, String name, float size, double corner, Cut cut, boolean fold) {
		/** Texture of the body, without its folder. */
		String body() {
			return key.isEmpty() ? "item/body" : "item/body_" + key;
		}

		Identifier texture() {
			return dev.resurgence.phone.ResurgencePhone.id("textures/" + body() + ".png");
		}
	}

	static final Model[] ALL = {
			new Model("", "Resurgence Phone", 1, 13, Cut.HOLE, false),
			new Model("duo", "iPhone Duo", 1, 8, Cut.DOT, true),
			new Model("fold", "Galaxy Z Fold7", 1, 5, Cut.DOT, true),
			new Model("mini", "iPhone 13 mini", 0.86F, 13, Cut.NOTCH, false),
			new Model("ultra", "Galaxy S26 Ultra", 1.02F, 7, Cut.DOT, false),
			new Model("promax", "iPhone 18 Pro Max", 1.02F, 15, Cut.ISLAND, false)};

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
			case HOLE -> ui.disc(80, 8, 3.1, 0xFF000000);
			case DOT -> ui.disc(80, 7.6, 2.3, 0xFF000000);
			case ISLAND -> ui.round(68, 4, 24, 8, 4, 0xFF000000);
			case NOTCH -> {
				ui.rect(56, 0, 48, 5, 0xFF080809);
				ui.round(56, -4, 48, 14, 5, 0xFF080809);
				ui.disc(94, 5, 1.6, 0xFF1B2333);
			}
		}
	}
}
