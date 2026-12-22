/** Small helpers for building the page. */
class Dom {
    // #region building
    /**
     * Finds an element by id.
     * @param {string} id
     * @returns {HTMLElement}
     */
    static get(id) {
        let element = document.getElementById(id);
        return element;
    }

    /**
     * Makes an element with a class, text and children. Text is never read as HTML.
     * @param {string} tag
     * @param {string} name
     * @param {string} text
     * @param {HTMLElement[]} children
     * @returns {HTMLElement}
     */
    static make(tag, name = "", text = "", children = []) {
        let element = document.createElement(tag);
        element.className = name;
        element.textContent = text;
        element.append(...children);
        return element;
    }

    /**
     * Makes a button.
     * @param {string} text
     * @param {Function} on_click
     * @returns {HTMLElement}
     */
    static button(text, on_click) {
        let button = Dom.make("button", "", text);
        button.addEventListener("click", on_click);
        return button;
    }

    /**
     * Makes a picture that hides itself when it cannot be loaded.
     * @param {string} address
     * @returns {HTMLElement}
     */
    static picture(address) {
        let picture = Dom.make("img");
        picture.alt = "";
        picture.addEventListener("error", () => { picture.hidden = true; });
        picture.src = address;
        return picture;
    }

    /**
     * Makes a settings row with a label and a control.
     * @param {string} label
     * @param {HTMLElement} control
     * @returns {HTMLElement}
     */
    static row(label, control) {
        let name = Dom.make("span", "", label);
        return Dom.make("label", "settings_row", "", [name, control]);
    }
    // #endregion building
}

/** Turns numbers into text. */
class Words {
    // #region texts
    /**
     * @param {number} time_ms
     * @returns {string} Time of day.
     */
    static clock(time_ms) {
        let time = new Date(time_ms);
        return time.toLocaleTimeString("en-GB");
    }

    /**
     * @param {number} time_ms
     * @returns {string} Day and time.
     */
    static moment(time_ms) {
        let time = new Date(time_ms);
        return time.toLocaleDateString("en-GB", {weekday: "short", day: "numeric", month: "short"}) + ", " + Words.clock(time_ms);
    }

    /**
     * @param {number} bytes
     * @returns {string} Size in GB.
     */
    static size(bytes) {
        let gigabytes = bytes / 1e9;
        return gigabytes.toFixed(1) + " GB";
    }

    /**
     * @param {number} minute Minute of the day.
     * @returns {string} Time as 07:30.
     */
    static hour(minute) {
        let parts = [Math.floor(minute / 60), minute % 60];
        return parts.map((part) => String(part).padStart(2, "0")).join(":");
    }
    // #endregion texts
}

/** The live view with its buttons and the grid of watched zones. */
class LivePage {
    constructor(api) {
        this.api = api;
        this.zones = "";
        this.status = {};
        Dom.get("record_button").addEventListener("click", () => this.api.order("record", !this.status.on));
        Dom.get("light_button").addEventListener("click", () => this.api.order("torch", !this.status.torch));
        Dom.get("pin_button").addEventListener("click", () => this.api.order("pin", true));
        this.build_zones();
    }

    // #region showing
    /** Asks the phone for pictures. */
    show() {
        this.is_shown = true;
        this.api.set_live(true);
    }

    /** Stops the pictures, which saves the phone's battery. */
    hide() {
        this.is_shown = false;
        Dom.get("live_picture").removeAttribute("src");
        this.api.set_live(false);
    }

    /**
     * Shows the newest state of the phone.
     * @param {object} state
     */
    update(state) {
        let status = state.status;
        let can_show = Boolean(state.connected && (status.recording || status.ready));
        let picture = Dom.get("live_picture");
        this.status = status;
        if (this.is_shown && can_show && !picture.getAttribute("src")) {
            picture.src = state.media + "live?" + Date.now();
        }
        if (!can_show) {
            picture.removeAttribute("src");
        }
        picture.hidden = !can_show;
        Dom.get("live_hint").hidden = can_show;
        Dom.get("live_hint").textContent = state.connected
            ? "Start recording on the phone, or switch on Stay ready for the PC there. Android demands this before a PC may use the camera."
            : "No phone connected. Open Settings to pair one.";
        this.update_buttons(state.connected, status);
        this.update_facts(status);
        this.update_zones(status, can_show);
    }

    update_buttons(is_connected, status) {
        let record = Dom.get("record_button");
        record.textContent = status.on ? "Stop recording" : "Start recording";
        record.disabled = !is_connected || !(status.on || status.ready);
        Dom.get("light_button").disabled = !is_connected;
        Dom.get("light_button").classList.toggle("is_on", Boolean(status.torch));
        Dom.get("pin_button").disabled = !status.recording;
    }

    update_facts(status) {
        let rests = {HOT: "Resting, too hot", LOW: "Resting, battery low"};
        let doing = rests[status.rest] || (status.recording ? "Recording" : (status.on ? "Outside armed hours" : "Stopped"));
        let facts = status.level === undefined ? [] : [
            ["State", doing],
            ["Use", status.guard ? "Security camera" : "Dash cam"],
            ["Battery", status.level + "%" + (status.charging ? ", charging" : "")],
            ["Heat", status.degrees + " C"],
            ["Free space", Words.size(status.free)]];
        let rows = facts.map((fact) => Dom.make("div", "", "", [Dom.make("dt", "", fact[0]), Dom.make("dd", "", fact[1])]));
        Dom.get("live_facts").replaceChildren(...rows);
    }
    // #endregion showing

    // #region zones
    build_zones() {
        for (let index = 0; index < 144; index++) {
            let cell = Dom.button("", () => this.toggle_zone(index));
            cell.setAttribute("aria-label", "Zone " + (index + 1));
            Dom.get("zone_grid").append(cell);
        }
    }

    update_zones(status, can_show) {
        Dom.get("zone_grid").hidden = !(can_show && status.guard);
        this.zones = status.zones && status.zones.length === 144 ? status.zones : "1".repeat(144);
        this.paint_zones();
    }

    paint_zones() {
        let cells = [...Dom.get("zone_grid").children];
        cells.forEach((cell, index) => cell.classList.toggle("is_on", this.zones[index] === "1"));
    }

    toggle_zone(index) {
        let flipped = this.zones[index] === "1" ? "0" : "1";
        this.zones = this.zones.slice(0, index) + flipped + this.zones.slice(index + 1);
        this.status.zones = this.zones;
        this.paint_zones();
        this.api.set_phone({zones: this.zones});
    }
    // #endregion zones
}

/** One long line per day; clips play one after the other. */
class HistoryPage {
    constructor(api) {
        this.api = api;
        this.media = "";
        this.data = {start: 0, end: 1, clips: [], events: []};
        this.clip = null;
        this.player = Dom.get("player");
        this.cursor = Dom.make("u");
        this.build();
    }

    // #region setup
    build() {
        Dom.get("day_list").addEventListener("change", (event) => this.open_day(event.target.value));
        Dom.get("day_line").addEventListener("click", (event) => this.on_line(event));
        Dom.get("export_button").addEventListener("click", () => this.clip && this.api.export(this.clip.id));
        this.player.addEventListener("timeupdate", () => this.on_time());
        this.player.addEventListener("ended", () => this.play_next());
        this.player.addEventListener("error", () => this.play_easy());
        this.player.addEventListener("loadedmetadata", () => this.player.videoWidth === 0 && this.play_easy());
    }

    /** Loads the days, and opens the newest one the first time. */
    async show() {
        let days = await this.api.days();
        let chosen = Dom.get("day_list").value || days[0];
        Dom.get("day_list").replaceChildren(...days.map((day) => new Option(day, day, false, day === chosen)));
        if (days.length && !this.clip) {
            await this.open_day(chosen);
        }
    }

    /** Stops playing. */
    hide() {
        let player = this.player;
        player.pause();
    }
    // #endregion setup

    // #region day
    async open_day(day) {
        this.data = await this.api.day(day);
        let marks = this.data.clips.map((clip) => this.mark("i", clip.start, clip.end, clip.copied ? "" : "is_away"));
        let events = this.data.events.map((event) => this.mark("b", event.time, event.time, "", event.reason + " " + Words.clock(event.time)));
        Dom.get("day_line").replaceChildren(...marks, ...events, this.cursor);
        let steps = [0, 1, 2, 3, 4, 5, 6];
        let hours = steps.map((step) => this.first() + (this.last() - this.first()) * step / 6);
        Dom.get("day_hours").replaceChildren(...hours.map((time) => Dom.make("span", "", Words.clock(time).slice(0, 5))));
        let first = this.data.clips.find((clip) => clip.copied);
        Dom.get("day_time").textContent = first ? "" : "The clips of this day are not copied yet.";
        if (first) {
            this.play(first, 0, false);
        }
    }

    first() {
        let clips = this.data.clips;
        return clips.length ? clips[0].start : this.data.start;
    }

    last() {
        let clips = this.data.clips;
        return clips.length ? clips[clips.length - 1].end : this.data.end;
    }

    mark(tag, start, end, name, title = "") {
        let mark = Dom.make(tag, name);
        let length = this.last() - this.first();
        mark.style.left = (start - this.first()) / length * 100 + "%";
        if (end > start) {
            mark.style.width = (end - start) / length * 100 + "%";
        }
        mark.title = title;
        return mark;
    }

    on_line(event) {
        let box = Dom.get("day_line").getBoundingClientRect();
        let time = this.first() + (event.clientX - box.left) / box.width * (this.last() - this.first());
        this.play_at(time);
    }
    // #endregion day

    // #region playing
    /**
     * Opens the day and clip of a moment, a few seconds before it.
     * @param {number} time_ms
     */
    async open_moment(time_ms) {
        let time = new Date(time_ms);
        let day = [time.getFullYear(), time.getMonth() + 1, time.getDate()].map((part) => String(part).padStart(2, "0")).join("-");
        Dom.get("day_list").value = day;
        await this.open_day(day);
        this.play_at(time_ms - 5000);
    }

    play_at(time_ms) {
        let clips = this.data.clips.filter((clip) => clip.copied);
        let clip = clips.find((each) => each.end > time_ms);
        if (clip) {
            this.play(clip, Math.max(0, time_ms - clip.start) / 1000, true);
        }
    }

    async play(clip, second, is_playing) {
        this.clip = clip;
        this.is_easy = false;
        this.is_playing = is_playing;
        this.load("clip/", second);
        let details = await this.api.clip(clip.id);
        let seen = details ? details.seen : [];
        let buttons = seen.map((each) => Dom.button(each.title + " " + Words.clock(each.first), () => this.play_at(each.first)));
        Dom.get("clip_seen").replaceChildren(...buttons);
    }

    load(kind, second) {
        this.second = second;
        this.player.src = this.media + kind + this.clip.id + "#t=" + second;
        if (this.is_playing) {
            this.player.play().catch(() => {});
        }
    }

    play_easy() {
        if (this.is_easy || !this.clip) {
            return;
        }
        this.is_easy = true;
        Dom.get("day_time").textContent = "Preparing this clip...";
        this.load("easy/", this.second);
    }

    play_next() {
        let clips = this.data.clips.filter((clip) => clip.copied && clip.start > this.clip.start);
        if (clips.length) {
            this.play(clips[0], 0, true);
        }
    }

    on_time() {
        if (!this.clip) {
            return;
        }
        let time = this.clip.start + this.player.currentTime * 1000;
        this.cursor.style.left = (time - this.first()) / (this.last() - this.first()) * 100 + "%";
        Dom.get("day_time").textContent = Words.clock(time);
    }
    // #endregion playing
}

/** The list of events. */
class EventsPage {
    constructor(api, on_open) {
        this.api = api;
        this.on_open = on_open;
        this.media = "";
    }

    // #region showing
    /** Loads the newest events. */
    async show() {
        let events = await this.api.events();
        let rows = events.map((event) => this.row(event));
        let empty = Dom.make("p", "page_hint", "No events yet. Crashes, hard hits and movement appear here.");
        Dom.get("event_list").replaceChildren(...(rows.length ? rows : [empty]));
    }

    row(event) {
        let text = Dom.make("div", "", "", [Dom.make("strong", "", event.reason), Dom.make("div", "list_quiet", Words.moment(event.time))]);
        let parts = event.picture ? [Dom.picture(this.media + "event/" + event.time), text] : [text];
        parts.push(event.clip ? Dom.button("Play", () => this.on_open(event.time)) : Dom.make("span", "list_quiet", "No clip"));
        return Dom.make("div", "list_row", "", parts);
    }

    /** Frees the pictures. */
    hide() {
        let list = Dom.get("event_list");
        list.replaceChildren();
    }
    // #endregion showing
}

/** Plates, faces, people and vehicles, with names and search. */
class SeenPage {
    constructor(api, on_open) {
        this.api = api;
        this.on_open = on_open;
        this.media = "";
        Dom.get("seen_text").addEventListener("input", () => this.show());
        Dom.get("seen_kind").addEventListener("change", () => this.show());
        Dom.get("look_button").addEventListener("click", () => this.api.look_now());
    }

    // #region showing
    /** Loads what fits the search. */
    async show() {
        let rows = await this.api.seen(Dom.get("seen_text").value, Dom.get("seen_kind").value);
        let cards = rows.length ? rows.map((row) => this.card(row)) : [await this.empty()];
        Dom.get("seen_list").replaceChildren(...cards);
    }

    async empty() {
        let settings = await this.api.settings();
        let is_ready = settings.ready.plates || settings.ready.objects;
        return Dom.make("p", "page_hint", is_ready ? "Nothing found yet." : "Recognition is not installed. See Settings.");
    }

    card(row) {
        let times = row.thing ? ", " + row.times + (row.times === 1 ? " time" : " times") : "";
        let parts = [Dom.picture(this.media + "picture/" + row.sighting), Dom.make("strong", "", row.title),
            Dom.make("span", "list_quiet", Words.moment(row.last) + times)];
        if (row.thing) {
            parts.push(this.name_field(row), Dom.button("Forget", () => this.forget(row)));
        }
        parts.push(Dom.button("Play", () => this.on_open(row.last)));
        return Dom.make("div", "seen_card", "", parts);
    }

    name_field(row) {
        let field = Dom.make("input");
        field.value = row.name;
        field.placeholder = "Give it a name";
        field.addEventListener("change", async () => {
            await this.api.name_thing(row.thing, field.value);
            this.show();
        });
        return field;
    }

    async forget(row) {
        if (confirm("Delete " + row.title + " and all its pictures?")) {
            await this.api.forget_thing(row.thing);
            this.show();
        }
    }

    /** Frees the pictures. */
    hide() {
        let list = Dom.get("seen_list");
        list.replaceChildren();
    }
    // #endregion showing
}

/** Pairing, the phone's security settings and the PC's own settings. */
class SettingsPage {
    constructor(api) {
        this.api = api;
        this.state = {connected: false, status: {}};
        Dom.get("pair_button").addEventListener("click", () => this.show_code(this.api.pair_code()));
        Dom.get("new_code_button").addEventListener("click", () => this.renew());
    }

    // #region showing
    /** Builds both groups of settings. */
    async show() {
        this.build_phone();
        this.build_pc(await this.api.settings());
    }

    /** Hides the pairing code. */
    hide() {
        let box = Dom.get("pair_box");
        box.hidden = true;
    }

    async show_code(answer) {
        let code = await answer;
        Dom.get("pair_box").hidden = !code.text;
        Dom.get("pair_picture").innerHTML = code.svg;
        Dom.get("pair_text").value = code.text;
        if (!code.text) {
            alert("This PC has no network connection.");
        }
    }

    renew() {
        if (confirm("Make a new code? Paired phones must be paired again.")) {
            this.show_code(this.api.new_pair_code());
        }
    }
    // #endregion showing

    // #region phone
    build_phone() {
        let status = this.state.status;
        let block = Dom.get("phone_settings");
        if (!this.state.connected || status.guard === undefined) {
            block.replaceChildren();
            return;
        }
        let uses = [["Dash cam", 0], ["Security camera", 1]];
        let levels = [["Off", 0], ["Low", 1], ["Normal", 2], ["High", 3]];
        let motions = [["Only large things", 1], ["Normal", 2], ["Small things too", 3]];
        block.replaceChildren(Dom.make("h2", "", this.state.name),
            Dom.row("Use as", this.choice(uses, Number(status.guard), (value) => ({guard: value === 1}))),
            Dom.row("Crash detection", this.choice(levels, status.crash, (value) => ({crash: value}))),
            Dom.row("Movement to notice", this.choice(motions, status.motion, (value) => ({motion: value}))),
            Dom.row("Armed from", this.time(status.from, (value) => ({from: value, to: this.state.status.to}))),
            Dom.row("Armed until", this.time(status.to, (value) => ({from: this.state.status.from, to: value}))),
            Dom.make("p", "list_quiet", "The same time twice means always. Choose watched zones on the Live page."));
    }

    choice(options, value, change) {
        let list = Dom.make("select");
        list.append(...options.map((option) => new Option(option[0], option[1], false, option[1] === value)));
        list.addEventListener("change", () => this.api.set_phone(change(Number(list.value))));
        return list;
    }

    time(minute, change) {
        let field = Dom.make("input");
        field.type = "time";
        field.value = Words.hour(minute);
        field.addEventListener("change", () => {
            let parts = field.value.split(":").map(Number);
            let changes = change(parts[0] * 60 + parts[1]);
            Object.assign(this.state.status, changes);
            this.api.set_phone(changes);
        });
        return field;
    }
    // #endregion phone

    // #region pc
    build_pc(settings) {
        let ready = settings.ready;
        let rows = [Dom.make("h2", "", "This PC"),
            Dom.row("Back up new clips by itself", this.check("auto_backup", settings.auto_backup)),
            Dom.row("Space for clips, in GB", this.number(settings.keep_gb)),
            Dom.row("Read licence plates", this.check("plates", settings.plates, ready.plates)),
            Dom.row("Find people and vehicles", this.check("objects", settings.objects, ready.objects)),
            Dom.row("Recognize faces, only on this PC", this.check("faces", settings.faces, ready.faces))];
        if (settings.is_built) {
            rows.push(Dom.row("Start with Windows", this.check("autostart", settings.autostart)));
        }
        if (!ready.plates || !ready.objects) {
            rows.push(Dom.make("p", "list_quiet", "Recognition is not installed yet. The README tells how."));
        }
        rows.push(Dom.button("Open clip folder", () => this.api.open_folder()), Dom.button("Back up now", () => this.api.back_up_now()));
        Dom.get("pc_settings").replaceChildren(...rows);
    }

    check(name, value, is_ready = true) {
        let box = Dom.make("input");
        box.type = "checkbox";
        box.checked = value && is_ready;
        box.disabled = !is_ready;
        box.addEventListener("change", () => this.api.set_settings({[name]: box.checked}));
        return box;
    }

    number(value) {
        let field = Dom.make("input");
        field.type = "number";
        field.value = value;
        field.addEventListener("change", () => {
            let wanted = Math.min(4000, Math.max(5, Math.round(Number(field.value)) || 40));
            field.value = wanted;
            this.api.set_settings({keep_gb: wanted});
        });
        return field;
    }
    // #endregion pc
}

/** Switches pages and keeps the top line up to date. */
class DashCamPage {
    constructor(api) {
        this.api = api;
        this.current = "";
        let open = (time) => this.open_moment(time);
        this.pages = {live: new LivePage(api), history: new HistoryPage(api), events: new EventsPage(api, open),
            seen: new SeenPage(api, open), settings: new SettingsPage(api)};
        this.buttons = [...Dom.get("tabs").children];
        this.buttons.forEach((button) => button.addEventListener("click", () => this.select(button.dataset.page)));
    }

    // #region pages
    /** Opens the live page and asks for the state every second. A lost first call then does no harm. */
    start() {
        this.select("live");
        this.update();
        setInterval(() => this.update(), 1000);
    }

    async select(name) {
        if (this.current) {
            this.pages[this.current].hide();
        }
        this.current = name;
        this.buttons.forEach((button) => button.classList.toggle("is_on", button.dataset.page === name));
        Object.keys(this.pages).forEach((page) => { Dom.get("page_" + page).hidden = page !== name; });
        await this.pages[name].show();
    }

    async open_moment(time) {
        await this.select("history");
        await this.pages.history.open_moment(time);
    }
    // #endregion pages

    // #region state
    async update() {
        let state = await this.api.state();
        Object.values(this.pages).forEach((page) => { page.media = state.media; });
        this.pages.settings.state = state;
        this.pages.live.update(state);
        Dom.get("dot").classList.toggle("is_on", state.connected);
        Dom.get("phone_line").textContent = this.line(state);
        Dom.get("problem").hidden = !state.problem;
        Dom.get("problem").textContent = state.problem;
    }

    line(state) {
        let parts = [state.connected ? state.name + " connected" : "No phone connected"];
        if (state.copy.size) {
            parts.push("copying " + Math.round(state.copy.done / state.copy.size * 100) + "%");
        }
        parts.push(state.totals.copied + " clips here, " + Words.size(state.totals.bytes));
        if (state.totals.waiting) {
            parts.push(state.totals.waiting + " waiting");
        }
        if (state.looking) {
            parts.push("looking through clips");
        }
        return parts.join(", ");
    }
    // #endregion state
}

/** Starts the page once, whether the program is ready before or after this script. */
class Starter {
    static start() {
        if (!Starter.is_started && window.pywebview && window.pywebview.api.state) {
            Starter.is_started = true;
            new DashCamPage(window.pywebview.api).start();
        }
    }
}

window.addEventListener("pywebviewready", Starter.start);
Starter.start();
