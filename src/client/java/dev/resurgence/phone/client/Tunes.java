package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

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
			aside[data-testid=now-playing-bar]>div:last-child>div{flex-wrap:wrap!important;height:auto!important;row-gap:4px}
			aside[data-testid=now-playing-bar]>div:last-child>div>div:nth-child(-n+2){width:100%!important;flex:0 0 100%!important}
			aside[data-testid=now-playing-bar]>div:last-child>div>div:nth-child(3){display:none!important}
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
			if(C.contains('rpLib')&&W.rpAt!==location.href)C.remove('rpLib');
			return JSON.stringify({url:location.href,types:!!a&&(a.tagName==='INPUT'&&a.type!=='range'&&a.type!=='checkbox'||a.tagName==='TEXTAREA'||a.isContentEditable),plays:!!W.rpM&&[...W.rpM].some(m=>!m.paused&&!m.ended),lib:C.contains('rpLib'),search:location.pathname.startsWith('/search'),ad})})()""";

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
		return SCRIPT;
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
		// the page passes there by itself for a moment too
		asks = url().matches("https://(accounts\\.spotify\\.com/([a-zA-Z-]+/)?(v\\d+/)?login|www\\.spotify\\.com/([a-zA-Z-]+/)?signup).*") ? asks + 1 : 0;
		if (asks > 1) {
			asks = 0;
			signIn("https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F");
		} else if (url().startsWith(FRONT)) last = url();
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

	static void pause() {
		if (playing()) PAGE.js("(()=>{const b=document.querySelector('[data-testid=control-button-playpause]');if(b)b.click();else window.rpM.forEach(m=>m.pause())})()");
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
		if (PAGE.state == State.OFF && PhoneView.visible()) PAGE.open(last);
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
