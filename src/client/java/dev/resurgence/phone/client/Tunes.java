package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * CrafTunes: the site of Spotify with the account of the player, in the shape of a phone. The music goes on while the
 * phone is in the pocket.
 */
final class Tunes extends Page {
	static final Tunes PAGE = new Tunes();
	private static final String FRONT = "https://open.spotify.com/";
	private static final int DARK = 0xFF000000;

	/** The page is made for a wide window: on a standing phone the library is a screen of its own and the bar below has two rows. */
	private static final String NARROW = """
			@media(max-width:640px){
			body{min-width:0!important}
			[data-testid=root]>div:has(>#Desktop_LeftSidebar_Id){grid-template-columns:0 minmax(0,1fr) 0!important;column-gap:0!important}
			#Desktop_LeftSidebar_Id,[data-testid=root] div:has(>div>div>#Desktop_PanelContainer_Id),[data-testid="LayoutResizer__resize-bar"]{display:none!important}
			#main-view{grid-column:1/-1!important;width:100%!important;min-width:0!important}
			#global-nav-bar{min-width:0!important;width:100%!important}
			[data-testid=unauth-user-widget-link],[data-testid=signup-button]{display:none!important}
			html.rpLib #Desktop_LeftSidebar_Id{display:block!important;position:fixed!important;left:0!important;right:0!important;top:64px!important;bottom:112px!important;width:auto!important;z-index:60}
			html.rpLib #Desktop_LeftSidebar_Id nav,html.rpLib #Desktop_LeftSidebar_Id nav>div{width:100%!important}
			aside[data-testid=now-playing-bar]{min-width:0!important}
			[data-testid=signup-bar]{padding:6px 12px!important}
			aside[data-testid=now-playing-bar],aside[data-testid=now-playing-bar] :has([rp-bar]){height:auto!important;min-width:0!important}
			[rp-bar]{display:flex!important;flex-flow:row wrap!important;height:auto!important;min-width:0!important;width:100%!important;row-gap:6px!important;box-sizing:border-box!important}
			[rp-part]{flex:0 0 100%!important;width:100%!important;min-width:0!important;max-width:none!important;margin:0!important;box-sizing:border-box!important}
			[rp-part=play]{display:flex!important;justify-content:center!important}
			[rp-part=play] [data-testid=player-controls]{width:100%!important;max-width:none!important;min-width:0!important}
			[rp-part=more]{display:none!important}
			}
			#global-nav-bar a[href*="/download"],[data-testid=upgrade-button],[data-testid=ad-slot-container],[data-testid=embedded-ad],[data-testid=leaderboard-ad-element],[data-testid=hpto-container],[data-testid=test-ad-container]{display:none!important}
			""";

	/** The shape of the page, and the loudness of the phone over the one that is chosen in the page. */
	private static final String SCRIPT = """
			(()=>{const W=window;if(W.rpM||W!==W.top)return;const M=W.rpM=new Set(),P=HTMLMediaElement.prototype,own=Object.getOwnPropertyDescriptor(P,'volume'),play=P.play;let loud=1;
			const put=m=>own.set.call(m,(m.rpV===undefined?own.get.call(m):m.rpV)*loud);
			Object.defineProperty(P,'volume',{configurable:true,enumerable:true,get(){return this.rpV===undefined?own.get.call(this):this.rpV},set(v){if(!(v>=0&&v<=1))return own.set.call(this,v);this.rpV=v;put(this)}});
			P.play=function(){if(!M.has(this)){M.add(this);this.rpV=this.volume;put(this)}return play.call(this)};
			W.rpLoud=v=>{if(v!==loud){loud=v;M.forEach(put)}};
			const add=()=>{const s=document.createElement('style');s.textContent=%s;document.documentElement.appendChild(s)};
			if(document.documentElement)add();else addEventListener('DOMContentLoaded',add)})()""".formatted(new Gson().toJson(NARROW));

	/** An advertisement of an account that does not pay is not heard. */
	private static final String LOOK = """
			(()=>{const W=window,C=document.documentElement.classList,a=document.activeElement,q=s=>document.querySelector(s);
			const ad=!!q('[data-testid=context-item-info-ad-subtitle],[data-testid=now-playing-widget] [data-testid*="ad-"]')||/^(spotify\\s.\\s)?(advertisement|pubblicit|annuncio)/i.test(document.title);
			if(W.rpLoud)W.rpLoud(ad?0:%s);
			// the parts of the bar below, whatever is around them: the song, its buttons, and the rest (lyrics, queue, device, loudness)
			const song=q('[data-testid=now-playing-widget]'),keys=q('[data-testid=player-controls]');
			if(song&&keys){let b=song;while(!b.contains(keys))b=b.parentElement;b.setAttribute('rp-bar','');for(const k of b.children)k.setAttribute('rp-part',k.contains(song)?'song':k.contains(keys)?'play':'more')}
			// what plays; with the music in the app of the computer the browser itself does not know it, the bar does
			const md=navigator.mediaSession&&navigator.mediaSession.metadata,info=(k,own)=>{const e=q('[data-testid=context-item-info-'+k+']');return (own||e&&e.textContent||'').trim().slice(0,200)};
			if(C.contains('rpLib')&&W.rpAt!==location.href)C.remove('rpLib');
			return JSON.stringify({url:location.href,types:!!a&&(a.tagName==='INPUT'&&a.type!=='range'&&a.type!=='checkbox'||a.tagName==='TEXTAREA'||a.isContentEditable),song:ad?'':info('title',md&&md.title),artist:info('subtitles',md&&md.artist),cover:md&&md.artwork.length?md.artwork[md.artwork.length-1].src:(q('[data-testid=now-playing-widget] img')||{src:''}).src,
			plays:!!W.rpM&&[...W.rpM].some(m=>!m.paused&&!m.ended)||/paus/i.test((q('[data-testid=control-button-playpause]')||{ariaLabel:''}).ariaLabel),lib:C.contains('rpLib'),search:location.pathname.startsWith('/search'),ad})})()""";

	/**
	 * With the music in the app of the computer the page never asks for the protection of the songs, so the browser does not
	 * load it: recorders like Instant Replay of NVIDIA stop when a program has it. The page alone cannot play then.
	 */
	private static final String SILENT = "Navigator.prototype.requestMediaKeySystemAccess=()=>Promise.reject(new DOMException('','NotSupportedError'));";

	private static String last = FRONT;
	private static int asks;
	private static boolean video;

	private Tunes() {
		super("spotify", App.TUNES, 3, false);
	}

	@Override
	String icon() {
		return "craftunes";
	}

	@Override
	String script() {
		// the button that chooses the device is among the ones that a phone hides
		return Store.settings.musicPc ? SILENT + SCRIPT.replace("more]{display:none", "more]{display:flex!important;justify-content:center") : SCRIPT;
	}

	@Override
	String look() {
		return LOOK.formatted(loud());
	}

	@Override
	boolean busy() {
		return playing();
	}

	@Override
	void saw(JsonObject o) {
		song();
		// the page passes there by itself for a moment too
		asks = url().matches("https://(accounts\\.spotify\\.com/([a-zA-Z-]+/)?(v\\d+/)?login|www\\.spotify\\.com/([a-zA-Z-]+/)?signup).*") ? asks + 1 : 0;
		if (asks > 1) {
			asks = 0;
			signIn("https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F");
		} else if (url().startsWith(FRONT)) last = url();
	}

	/** Where the music comes from; the page starts again, because it is told only at its start. */
	static void swap() {
		boolean pc = !Store.settings.musicPc;
		if (pc && program() == null) {
			toast(tr("music.none"));
			return;
		}
		Store.settings.musicPc = pc;
		Store.saveSettings();
		PAGE.close();
		if (pc) toast(tr("music.how"));
	}

	/** How the app of Spotify starts without its window in front; null when it is not on this computer. */
	private static List<String> program() {
		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		if (os.contains("mac")) return Files.exists(Path.of("/Applications/Spotify.app")) ? List.of("open", "-gja", "Spotify") : null;
		if (!os.contains("win")) return Files.exists(Path.of("/usr/bin/spotify")) ? List.of("/usr/bin/spotify") : null;
		String roaming = System.getenv("APPDATA"), local = System.getenv("LOCALAPPDATA");
		// the one of the site, then the one of the store, which is a link that Java cannot follow
		if (roaming != null && Files.exists(Path.of(roaming, "Spotify", "Spotify.exe"))) return List.of(Path.of(roaming, "Spotify", "Spotify.exe").toString(), "--minimized");
		if (local != null && Files.exists(Path.of(local, "Microsoft", "WindowsApps", "Spotify.exe"), LinkOption.NOFOLLOW_LINKS)) return List.of(Path.of(local, "Microsoft", "WindowsApps", "Spotify.exe").toString(), "--minimized");
		return null;
	}

	private static void startProgram() {
		// a second start would bring its window in front of the game
		if (ProcessHandle.allProcesses().anyMatch(p -> p.info().command().orElse("").toLowerCase(Locale.ROOT).matches(".*[/\\\\]spotify(\\.exe)?"))) return;
		List<String> line = program();
		if (line == null) {
			toast(tr("music.none"));
			return;
		}
		try {
			new ProcessBuilder(line).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
		} catch (IOException e) {
			ResurgencePhone.LOG.warn("Cannot start Spotify", e);
			toast(tr("music.none"));
		}
	}

	static boolean playing() {
		return PAGE.is("plays");
	}

	@Override
	void tick() {
		super.tick();
		if (Tube.playing() && !video) pause();
		video = Tube.playing();
	}

	/** The picture of the song, when it has arrived. */
	static volatile BufferedImage cover;
	private static volatile String coverOf = "";
	private static String heard = "";
	private static HttpClient http;

	private static void song() {
		String from = PAGE.text("cover"), now = PAGE.text("song") + "\n" + PAGE.text("artist");
		if (!from.equals(coverOf)) {
			coverOf = from;
			cover = null;
			if (from.matches("https://[a-z0-9-]+\\.(scdn\\.co|spotifycdn\\.com)/[\\w/.-]+")) {
				if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
				http.sendAsync(HttpRequest.newBuilder(URI.create(from)).timeout(Duration.ofSeconds(12)).build(), HttpResponse.BodyHandlers.ofByteArray()).thenAccept(r -> {
					try {
						BufferedImage img = r.statusCode() == 200 ? ImageIO.read(new ByteArrayInputStream(r.body())) : null;
						if (from.equals(coverOf)) cover = img;
						dirty();
					} catch (IOException e) {
						ResurgencePhone.LOG.debug("Cover of the song", e);
					}
				});
			}
		}
		if (!playing() || PAGE.text("song").isEmpty() || now.equals(heard)) return;
		heard = now;
		// with the phone away the song is told at the top of the game; a message that is there now stays
		if (!PhoneView.out() && PhoneHud.current() == null) PhoneHud.notice(new Note("play", 0xFF1DB954, PAGE.text("song"), PAGE.text("artist"), App.TUNES, null, null));
	}

	static void pause() {
		if (playing()) toggle();
	}

	static void toggle() {
		PAGE.js("(()=>{const b=document.querySelector('[data-testid=control-button-playpause]');if(b)b.click();else window.rpM.forEach(m=>m.pause())})()");
	}

	static void previous() {
		PAGE.js("document.querySelector('[data-testid=control-button-skip-back]')?.click()");
	}

	/** The song after this one. */
	static void next() {
		PAGE.js("document.querySelector('[data-testid=control-button-skip-forward]')?.click()");
	}

	static boolean back() {
		if (PAGE.state != State.ON) return false;
		if (PAGE.is("lib")) PAGE.js("document.documentElement.classList.remove('rpLib')");
		else if (PAGE.url().replaceAll("[?#].*|intl-[a-z]+/?", "").equals(FRONT)) return false;
		else PAGE.before(() -> go(App.HOME));
		return true;
	}

	private static boolean tab(String icon, String key, double x, boolean on) {
		int color = on ? WHITE : 0xFF9A9CA5;
		ui.icon(icon, x, 289, 3, color);
		ui.center(tr(key), x, 296, 1.8, color);
		return ui.clicked(x - 26, 283, 52, 21);
	}

	static void draw() {
		ui.fill(DARK);
		if (PAGE.state == State.OFF && PhoneView.visible()) {
			if (Store.settings.musicPc) startProgram();
			PAGE.open(last);
		}
		boolean on = PAGE.state == State.ON;
		if (ui.lie) {
			PAGE.draw(ui, ui.left, 16, ui.full, ui.h - 28, last);
			return;
		}
		if (on) {
			boolean lib = PAGE.is("lib"), search = !lib && PAGE.is("search");
			if (tab("home", "tunes.home", 28, !lib && !search)) PAGE.js("document.documentElement.classList.remove('rpLib');document.querySelector('[data-testid=home-button]')?.click()");
			else if (tab("search", "tunes.search", 80, search)) PAGE.js("document.documentElement.classList.remove('rpLib');document.querySelector('[data-testid=search-icon]')?.click();document.querySelector('[data-testid=search-input]')?.focus()");
			else if (tab("list", "tunes.library", 132, lib)) PAGE.js("window.rpAt=location.href;document.documentElement.classList.toggle('rpLib')");
		}
		PAGE.draw(ui, 0, 16, 160, 266, last);
	}
}
