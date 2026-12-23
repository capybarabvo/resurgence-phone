package dev.resurgence.phone;

import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Client only: the Minecraft server never receives anything from this mod. */
public final class ResurgencePhone {
	private ResurgencePhone() {}

	public static final String ID = "resurgence_phone";
	public static final Logger LOG = LoggerFactory.getLogger("Resurgence Phone");

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(ID, path);
	}
}
