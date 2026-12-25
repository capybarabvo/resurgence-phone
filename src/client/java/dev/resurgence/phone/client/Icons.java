package dev.resurgence.phone.client;

import java.awt.BasicStroke;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.HashMap;
import java.util.Map;

/**
 * Icons, card suits and chess pieces drawn for this mod on a 24x24 grid. A small language: capital letters fill, small
 * ones draw a line, a minus cuts the shape out. C circle (x y r), R rounded box (x y w h r), P points, A arc (x y r from
 * degrees), W width of the line.
 */
final class Icons {
	private Icons() {}

	private static final Map<String, String> SOURCE = new HashMap<>();
	/** Also used by the thread that paints. */
	private static final Map<String, Area> READY = new java.util.concurrent.ConcurrentHashMap<>();

	static Area get(String name) {
		return READY.computeIfAbsent(name, n -> SOURCE.containsKey(n) ? build(SOURCE.get(n)) : new Area());
	}

	/** The icon centred on 0,0 with this side. */
	static Shape at(String name, double cx, double cy, double side) {
		AffineTransform t = new AffineTransform();
		t.translate(cx, cy);
		t.scale(side / 24, side / 24);
		t.translate(-12, -12);
		return t.createTransformedShape(get(name));
	}

	private static Area build(String source) {
		Area all = new Area();
		double width = 2;
		for (String part : source.split(";")) {
			String[] t = part.strip().split(" +");
			boolean cut = t[0].startsWith("-");
			char op = t[0].charAt(cut ? 1 : 0);
			double[] v = new double[t.length - 1];
			for (int i = 0; i < v.length; i++) v[i] = Double.parseDouble(t[i + 1]);
			if (op == 'W') {
				width = v[0];
				continue;
			}
			Shape s = switch (Character.toUpperCase(op)) {
				case 'C' -> new Ellipse2D.Double(v[0] - v[2], v[1] - v[2], v[2] * 2, v[2] * 2);
				case 'R' -> new RoundRectangle2D.Double(v[0], v[1], v[2], v[3], v[4] * 2, v[4] * 2);
				case 'A' -> new Arc2D.Double(v[0] - v[2], v[1] - v[2], v[2] * 2, v[2] * 2, v[3], v[4], op == 'A' ? Arc2D.PIE : Arc2D.OPEN);
				default -> {
					Path2D p = new Path2D.Double();
					p.moveTo(v[0], v[1]);
					for (int i = 2; i < v.length; i += 2) p.lineTo(v[i], v[i + 1]);
					if (op == 'P') p.closePath();
					yield p;
				}
			};
			Area a = new Area();
			if (Character.isUpperCase(op)) a.add(new Area(s));
			// points are always stroked too, so their corners are round
			if (Character.isLowerCase(op) || op == 'P') {
				float w = (float) (op == 'P' ? Math.min(width, 1.2) : width);
				a.add(new Area(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND).createStrokedShape(s)));
			}
			if (cut) all.subtract(a);
			else all.add(a);
		}
		return all;
	}

	private static void add(String name, String source) {
		SOURCE.put(name, source);
	}

	static {
		String handset = "W 4.4; a 19 5 12 185 80; W 6; p 6.8 4.6 7.2 7.6; p 16.4 16.8 19.4 17.2";
		String slash = "; W 4.6; -p 4 3 20 21; W 2; p 4 3 20 21";
		String mic = "R 9 2 6 12 3; a 12 11 6.5 180 180; p 12 17.5 12 21; p 8.5 21 15.5 21";
		String video = "R 2 6 13 12 3; P 17.5 11 21.5 8.5 21.5 15.5 17.5 13";
		add("call", handset);
		add("hang", "W 4.4; a 12 23 12 40 100; W 6; p 3.6 14.6 5.4 16; p 20.4 14.6 18.6 16");
		add("message", "R 2.5 4 19 13.5 5; P 6.5 15 6.5 20.5 12.5 16");
		add("people", "C 16.5 8.5 3.2; A 16.5 20 6 0 180; -C 9 8 5.4; -A 9 21.4 8.6 0 180; C 9 8 4; A 9 20.5 7 0 180");
		add("person", "C 12 8 4.6; A 12 21.5 8.4 0 180");
		add("camera", "R 2 6.5 20 13.5 3.6; P 8.5 6.5 10 4 14 4 15.5 6.5; -C 12 13.2 4.4; C 12 13.2 2.6");
		add("album", "R 2.5 4 19 16 4; -C 8.4 9.4 2; -P 5.5 16.8 10 12.4 12.5 14.8 16 10.8 18.6 16.8");
		add("clock", "c 12 12 9; p 12 7 12 12 15.4 14");
		add("gear", "W 4.4; c 12 12 5.4; W 3.4; p 12 2.8 12 5; p 12 19 12 21.2; p 2.8 12 5 12; p 19 12 21.2 12; p 5.5 5.5 7 7; p 17 17 18.5 18.5; p 5.5 18.5 7 17; p 17 7 18.5 5.5");
		add("mic", mic);
		add("micoff", mic + slash);
		add("speaker", "P 3 9.5 7 9.5 12 5.5 12 18.5 7 14.5 3 14.5; a 12 12 4 -50 100; a 12 12 8 -50 100");
		add("speakeroff", "P 3 9.5 7 9.5 12 5.5 12 18.5 7 14.5 3 14.5; a 12 12 4 -50 100; a 12 12 8 -50 100" + slash);
		add("flip", "a 12 12 8 25 130; a 12 12 8 205 130; P 21 4 21 9.6 15.6 9.6; P 3 20 3 14.4 8.4 14.4");
		add("video", video);
		add("videooff", video + slash);
		add("rec", "W 2; c 12 12 9; C 12 12 5");
		add("wide", "W 2.4; p 4 9.4 4 4 9.4 4; p 14.6 4 20 4 20 9.4; p 20 14.6 20 20 14.6 20; p 9.4 20 4 20 4 14.6");
		add("share", "W 2; r 2.6 4.4 18.8 13 2.4; p 8.5 20.6 15.5 20.6; W 1.9; p 12 14 12 8.6; p 9.4 10.6 12 8 14.6 10.6");
		add("home", "P 12 2.6 21 10.4 21 21 14.6 21 14.6 14.6 9.4 14.6 9.4 21 3 21 3 10.4");
		add("reels", "W 2; r 3 3 18 18 4.6; P 10 8.4 16 12 10 15.6");
		add("eye", "W 2; a 12 19 12 36 108; a 12 5 12 216 108; C 12 12 3.2");
		add("search", "W 2.4; c 10.6 10.6 6.8; p 15.8 15.8 21 21");
		add("back", "W 2.6; p 15 5 8 12 15 19");
		add("send", "P 4 4 20.5 12 4 20 6.5 12; W 1.6; -p 6.5 12 13 12");
		add("flag", "W 2; p 6 21 6 4; P 6 4 18.6 4 15.6 8.6 18.6 13.2 6 13.2");
		add("trash", "p 4 6.4 20 6.4; p 9 6 9 3.4 15 3.4 15 6; P 6.4 9 17.6 9 16.6 20.6 7.4 20.6; W 1.6; -p 10 11.6 10.3 18; -p 14 11.6 13.7 18");
		add("bolt", "P 13.6 3 6 13.4 11.2 13.4 10.4 21 18 10.6 12.8 10.6");
		add("moon", "C 12 12 9; -C 16.4 8.4 7.6");
		add("timer", "c 12 13.5 7.6; p 12 13.5 12 9.4; p 10 2.6 14 2.6");
		add("grid", "W 1.7; r 3 3 18 18 3; p 9 3 9 21; p 15 3 15 21; p 3 9 21 9; p 3 15 21 15");
		add("spark", "P 11 4 12.8 10.2 19 12 12.8 13.8 11 20 9.2 13.8 3 12 9.2 10.2; P 19 3 19.7 5.3 22 6 19.7 6.7 19 9 18.3 6.7 16 6 18.3 5.3");
		add("lock", "R 5 10 14 11 3; W 2.2; a 12 8.6 4 0 180; p 8 8.6 8 11; p 16 8.6 16 11");
		add("bell", "A 12 10.5 6.4 0 180; P 6.2 10.5 17.8 10.5 19.6 16.6 4.4 16.6; C 12 19.4 2.2");
		add("in", "W 2.6; p 19 5 6 18; p 6 9 6 18 15 18");
		add("out", "W 2.6; p 5 19 18 6; p 9 6 18 6 18 15");
		add("heart", "C 7.7 9 4.7; C 16.3 9 4.7; P 4.6 12 12 20 19.4 12 12 9");
		add("wall", "r 4 3 16 18 3; P 7 17.6 10.6 12 13 15 14.6 13.4 17 17.6; C 15 8 1.6");
		add("plus", "W 2.6; p 12 5 12 19; p 5 12 19 12");
		add("insta", "r 3 3 18 18 5; C 9.6 10.4 2.7; C 14.4 10.4 2.7; P 7.8 12 12 16.6 16.2 12 12 10.4");
		add("sun", "C 12 12 4.6; p 12 2.6 12 4.4; p 12 19.6 12 21.4; p 2.6 12 4.4 12; p 19.6 12 21.4 12; p 5.4 5.4 6.6 6.6; p 17.4 17.4 18.6 18.6; p 5.4 18.6 6.6 17.4; p 17.4 6.6 18.6 5.4");
		add("snow", "W 1.8; p 12 3 12 21; p 4.2 7.5 19.8 16.5; p 4.2 16.5 19.8 7.5; p 9.6 4.6 12 7 14.4 4.6; p 9.6 19.4 12 17 14.4 19.4");
		add("theme", "c 12 12 8.6; A 12 12 8.6 90 180");
		add("games", "R 1.8 6.5 20.4 11.6 5.8; W 1.8; -p 7 9.8 7 14.8; -p 4.5 12.3 9.5 12.3; -C 15 13.8 1.4; -C 18 10.8 1.4");
		add("trophy", "P 7.4 3.4 16.6 3.4 16 10.6 12 14 8 10.6; W 1.8; a 6.6 6.6 2.8 90 180; a 17.4 6.6 2.8 -90 180; p 12 14 12 18; R 7.4 18 9.2 2.8 1.2");
		add("flag", "W 2.2; p 6 21 6 3.6; P 6.6 4.4 18 4.4 15.4 8.2 18 12 6.6 12");
		add("right", "W 2.6; p 9 5 16 12 9 19");
		add("down", "W 2.6; p 5 9 12 16 19 9");
		add("up", "W 2.6; p 5 15 12 8 19 15");
		add("drop", "W 2.6; p 6 5 12 11 18 5; p 6 12.6 12 18.6 18 12.6");
		add("turn", "W 2.6; a 12 12.6 7.4 70 270; P 11.4 1.6 17.4 5.6 11.4 9.4");
		add("hold", "W 2.2; p 4 8 20 8 16 4; p 20 16 4 16 8 20");
		add("duel", "W 2.4; p 4 4 18 18; p 20 4 6 18; p 3.4 15 9 20.6; p 20.6 15 15 20.6");
		add("check", "W 3; p 5 13 10 18 19 7");
		add("cross", "W 2.8; p 6 6 18 18; p 18 6 6 18");
		add("phone", "R 5.4 2 13.2 20 3; -R 7.2 5 9.6 12.6 1");
		add("play", "P 7.5 4.6 19.4 12 7.5 19.4");
		add("next", "P 5 5 15.4 12 5 19; R 16.4 5 2.8 14 1.2");
		add("prev", "P 19 5 8.6 12 19 19; R 4.8 5 2.8 14 1.2");
		add("pause", "R 5.6 4.4 4.4 15.2 1.4; R 14 4.4 4.4 15.2 1.4");
		add("skip", "P 5 4.6 15 12 5 19.4; R 16 4.6 3 14.8 1");
		add("before", "P 19 4.6 9 12 19 19.4; R 5 4.6 3 14.8 1");
		add("shuffle", "W 2.2; p 3 7 7 7 15 17 20 17; p 3 17 7 17 15 7 20 7; p 17.4 4 20.6 7 17.4 10; p 17.4 14 20.6 17 17.4 20");
		add("repeat", "W 2.2; p 4 12 4 7 19 7; p 16.4 3.6 19.8 7 16.4 10.4; p 20 12 20 17 5 17; p 7.6 13.6 4.2 17 7.6 20.4");
		add("list", "W 2.4; p 4 6 20 6; p 4 12 20 12; p 4 18 14 18");
		add("note", "C 7 17.6 3.4; C 17.4 15.6 3.4; W 2.2; p 9.4 17 9.4 5.6 19.8 3.6 19.8 15");
		add("folder", "R 2.4 6.4 19.2 13.4 2.4; P 3.6 7 3.6 4.6 9 4.6 11 7");
		// games
		add("block", "R 3.4 3.4 8 8 2; R 3.4 12.6 8 8 2; R 12.6 12.6 8 8 2; W 1.6; r 13.6 4.4 6 6 1.6");
		add("chess", "R 5 18 14 3 1; P 8 18 17 18 17 11.6 14.4 5 11.4 3 10.8 5.8 6 10.8 7.2 13.6 11 12.2 11.6 13.2 8 16.4; -C 11.8 8 0.9");
		add("jack", "C 8 13 4.2; C 16 13 4.2; P 12 3.4 18.8 10.8 5.2 10.8; P 12 13 14.6 20.8 9.4 20.8");
		add("snake", "W 3.8; p 4.6 19 13 19 13 12.6 5.6 12.6 5.6 5.8 16 5.8; C 17.4 5.8 3.1; -C 18.4 5 0.8");
		add("tetro", "R 2.2 6.4 6.2 6.2 1.4; R 8.9 6.4 6.2 6.2 1.4; R 15.6 6.4 6.2 6.2 1.4; R 8.9 13.1 6.2 6.2 1.4");
		add("ttt", "W 2.8; p 3.8 3.8 10 10; p 10 3.8 3.8 10; c 17 17 3.8");
		add("four", "C 7 7 4.2; W 2; c 17 7 3.2; c 7 17 3.2; C 17 17 4.2");
		add("react", "W 1.8; c 12 12 9.6; P 13 6 8 13 11.4 13 11 18 16 11 12.6 11");
		add("merge", "P 12 2.8 20 9 12 21.4 4 9; W 1.4; -p 4.6 9 19.4 9; -p 9 9 12 20; -p 15 9 12 20; -p 9 9 12 3.4; -p 15 9 12 3.4");
		add("flap", "C 9.6 13.6 6.2; C 14.6 8.2 4.4; P 18.4 7 22.4 8.6 18.4 10; -C 15.6 7.2 0.9; W 1.5; -a 9 12.6 3.6 180 150; W 1.6; p 8 19 8 22; p 11.4 19 11.4 22");
		add("run", "C 14.6 4.4 2.5; W 2.6; p 13 8.4 10.4 14 14.2 16.6 13 21.6; p 10.4 14 8.8 18 4 18.4; W 2.1; p 13 8.8 8.4 9 6.2 12.4; p 13.4 9 16.2 12 19.8 11.4");
		add("dial", "C 5.5 5 2.2; C 12 5 2.2; C 18.5 5 2.2; C 5.5 12 2.2; C 12 12 2.2; C 18.5 12 2.2; C 5.5 19 2.2; C 12 19 2.2; C 18.5 19 2.2");
		// suits
		add("suit0", SOURCE.get("jack"));
		add("suit1", SOURCE.get("heart"));
		add("suit2", "C 12 7.6 4.3; C 7.2 14 4.3; C 16.8 14 4.3; P 12 11 14.6 20.8 9.4 20.8");
		add("suit3", "P 12 2.6 18.6 12 12 21.4 5.4 12");
		// chess pieces, in the order of Chess
		add("piece1", "C 12 7.4 3.9; P 10.4 10 13.6 10 16 17.4 8 17.4; R 6 17.4 12 3.6 1.4");
		add("piece2", SOURCE.get("chess"));
		add("piece3", "C 12 3.4 1.6; P 12 4.8 16 10 14.4 13.6 9.6 13.6 8 10; P 10.2 13.6 13.8 13.6 15.4 17.6 8.6 17.6; R 5.4 17.6 13.2 3.4 1.2; W 1.3; -p 12.4 8 14 10.2");
		add("piece4", "P 6.4 4 8.8 4 8.8 5.8 10.8 5.8 10.8 4 13.2 4 13.2 5.8 15.2 5.8 15.2 4 17.6 4 16.6 8.8 7.4 8.8; P 8.6 8.8 15.4 8.8 16 17.2 8 17.2; R 5.4 17.2 13.2 3.8 1.2");
		add("piece5", "P 4.2 7.6 8.2 11.6 8.8 5.6 12 11 15.2 5.6 15.8 11.6 19.8 7.6 17.4 17 6.6 17; C 4 6.6 1.6; C 8.7 4.6 1.6; C 15.3 4.6 1.6; C 20 6.6 1.6; R 5.4 17.4 13.2 3.6 1.2");
		add("piece6", "W 2; p 12 1.8 12 8; p 9.6 4 14.4 4; C 7.8 11.2 4; C 16.2 11.2 4; P 5.6 13.4 18.4 13.4 16.6 17 7.4 17; P 12 6.8 14.4 13 9.6 13; R 5.4 17.4 13.2 3.6 1.2");
	}
}
