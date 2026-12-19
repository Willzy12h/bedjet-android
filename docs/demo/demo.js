(function () {
  'use strict';
  try {
    // === Simulated controls, profiles and programme timing ===
    const by = id => document.getElementById(id),
      esc = x =>
        String(x ?? '').replace(
          /[&<>"']/g,
          c =>
            ({
              '&': '&amp;',
              '<': '&lt;',
              '>': '&gt;',
              '"': '&quot;',
              "'": '&#39;',
            })[c]
        );
    const copy = o => JSON.parse(JSON.stringify(o)),
      clamp = (x, min, max) => Math.min(max, Math.max(min, x)),
      sum = (xs, fn = x => x) => xs.reduce((a, x) => a + fn(x), 0);
    const pad = n => String(n).padStart(2, '0'),
      round5 = x => Math.round(x / 5) * 5,
      half = x => Math.round(x * 2) / 2;
    const day = t => Math.floor(t / 1440),
      tod = t => ((Math.floor(t) % 1440) + 1440) % 1440;
    const days = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'],
      dow = t => (day(t) + 7003) % 7,
      shortDay = t => days[dow(t)].slice(0, 3);
    const hm = t => pad(Math.floor(tod(t) / 60)) + ':' + pad(tod(t) % 60),
      dh = t => shortDay(t) + ' ' + hm(t),
      mins = v => {
        const [h, m] = v.split(':').map(Number);
        return h * 60 + m;
      };
    const nextAt = (n, t) => day(n) * 1440 + t + (tod(n) >= t ? 1440 : 0),
      duration = n =>
        n >= 60 ? Math.floor(n / 60) + ' h' + (n % 60 ? ' ' + (n % 60) + ' min' : '') : Math.max(0, n) + ' min';
    const date = t =>
      new Date(Date.UTC(2026, 11, 17 + day(t))).toLocaleDateString('en-GB', {
        weekday: 'short',
        day: 'numeric',
        month: 'short',
        timeZone: 'UTC',
      });
    const secTime = n => Math.floor(n / 60) + ' min' + (n % 60 ? ' ' + pad(n % 60) + ' s' : '');
    const temps = {
      cool: [19, 31],
      heat: [22.5, 40],
      long_heat: [19, 33.5],
      dry: [20, 31],
      turbo: [43, 43],
      pause: [0, 0],
    };
    const names = {
      cool: 'Cool',
      heat: 'Heat',
      long_heat: 'Long heat',
      dry: 'Dry',
      turbo: 'Turbo',
      pause: 'No airflow',
      off: 'Off',
    };
    const modes = ['turbo', 'heat', 'long_heat', 'cool', 'dry', 'off'];
    const roundedF = n => Math.round((n * 18 + 320) / 10);
    function fahrenheitLabel(n) {
      const rounded = roundedF(n);
      const ambiguous = n >= 19 && n <= 40 && (rounded === roundedF(n - 0.5) || rounded === roundedF(n + 0.5));
      return (ambiguous ? ((n * 18 + 320) / 10).toFixed(1) : rounded) + '°F';
    }
    const temp = n => (n == null ? '—' : s.fahrenheit ? fahrenheitLabel(n) : n + '°C');
    const longHeatTable = [
      'ccccccccccccccc6666641',
      'ccccccccccccccc6666641',
      'ccccccccccccccc6666641',
      'ccccccccccccccc6666641',
      'ccccccccccccccc6666641',
      'ccccccccccccc666644421',
      'ccccccccccccc664444421',
      'ccccccccccccc664422221',
      'ccccccccccccc444422221',
      'ccccccccccccc444421111',
      'ccccccccccc44444421111',
      'cccccccccc444442211111',
      'ccccccccc4444442211111',
      'ccccccccc4444442211111',
      'cccccccc44444442211111',
      'cccccccc44444442211111',
      'cccccccc44444442211111',
      'cccccccc44444442211111',
      'cccccccc44444442211111',
      'cccccccc44444442211111',
    ];
    function maxTime(m, t, f) {
      if (m === 'turbo') return 10;
      if (m !== 'heat' || t < 30) return 719;
      return Math.min(
        719,
        60 * parseInt(longHeatTable[clamp(Math.round(f / 5) - 1, 0, 19)][clamp(Math.round(2 * (t - 30)), 0, 20)], 16)
      );
    }
    const ph = (mode, t, f, d) => ({
        mode,
        t,
        f,
        d,
      }),
      usual = {
        cool: ph('cool', 22, 40, 90),
        heat: ph('heat', 32, 40, 30),
        long_heat: ph('long_heat', 30, 35, 60),
        dry: ph('dry', 30, 60, 30),
        turbo: ph('turbo', 43, 100, 10),
        pause: ph('pause', 0, 0, 10),
      };
    const defaults = {
      turbo: ph('turbo', 43, 100, 10),
      heat: ph('heat', 40, 30, 30),
      long_heat: ph('long_heat', 30, 30, 150),
      cool: ph('cool', 22, 40, 719),
      dry: ph('dry', 28, 40, 30),
    };
    const middle = (mode, t, f, to, steps = 3, tTo = t) => ({
      mode,
      t,
      f,
      to,
      steps,
      tTo,
      quiet: false,
      quietFan: 20,
      settle: 30,
      rise: 40,
    });
    const napOpening = () => [ph('turbo', 43, 100, 10), ph('heat', 35, 30, 30)];
    const wakeDefaults = () => ({
      warm: ph('heat', 33, 40, 10),
      cool: ph('cool', 22, 50, 10),
      extendWarm: ph('heat', 32, 30, 30),
      extendCool: ph('cool', 22, 40, 30),
    });
    const practice = () => ({
      wakeButtons: ['warm', 'extendCool', 'off'],
      wakePresets: wakeDefaults(),
      boost: 15,
      gradual: false,
      allowLock: false,
      quietStatus: false,
      alerts: [],
      setupDone: true,
      bluetooth: true,
      nearby: true,
      battery: false,
      exact: false,
      fanCheck: false,
      themeMode: 'dark',
      widgetSize: '4x4',
      widgetAction: 'turbo',
      widgetStyle: 'quick',
      widgetPalette: 'app',
      widgetButtons: ['turbo', 'heat', 'cool', 'dry', 'long_heat', 'off'],
      widgetWallpaper: false,
      widgetSix: false,
      widgetWake: false,
      order: ['trend', 'nights', 'stages', 'figures', 'compare', 'noticed', 'timeline', 'history'],
      wakeRules: {},
      guardOn: false,
      guardUsual: 420,
      alarmSource: 'google',
      alarmRule: 'clock',
      singleClock: 'google',
      alarmApps: ['google', 'samsung', 'third'],
      unnamed: 'ask',
      cooldownSeen: false,
      savedCheckins: {},
      allowedSleepExport: false,
      setupSkip: [],
      quick: copy(defaults),
      previewRevision: 3,
    });
    function routine(id, name, start, mid, wake, after = [], other = {}) {
      return {
        id,
        name,
        start,
        mid,
        wake,
        after,
        season: 'none',
        guarded: false,
        bed: 1350,
        usual: 420,
        alarm: true,
        min: 5,
        max: 100,
        repeat: false,
        star: false,
        protect: false,
        tmin: 19,
        tmax: 43,
        ...other,
      };
    }
    function baseProfiles() {
      return [
        routine(
          'summer',
          'Summer Cool',
          [ph('cool', 22, 70, 30)],
          middle('cool', 22, 50, 25),
          [ph('heat', 30, 30, 20)],
          [ph('cool', 22, 40, 20)],
          {
            season: 'summer',
            star: true,
          }
        ),
        routine(
          'winter',
          'Winter Warm',
          [ph('turbo', 43, 100, 10), ph('heat', 35, 50, 30)],
          middle('long_heat', 29, 30, 20, 3, 27),
          [ph('heat', 34, 40, 30)],
          [ph('heat', 32, 30, 30)],
          {
            season: 'winter',
          }
        ),
        routine(
          'spring',
          'Spring/Autumn',
          [ph('heat', 32, 40, 20)],
          middle('cool', 22, 35, 20),
          [ph('heat', 32, 35, 25)],
          [],
          {
            season: 'spring',
          }
        ),
        routine(
          'hot',
          'Hot Sleeper',
          [ph('cool', 22, 100, 45)],
          {
            ...middle('cool', 22, 50, 45, 3),
            quiet: true,
            quietFan: 25,
          },
          [ph('cool', 22, 30, 20)],
          [ph('cool', 22, 40, 30)],
          {
            season: 'summer',
          }
        ),
        routine(
          'warm',
          'Warm Start, Cool Night',
          [ph('turbo', 43, 100, 10), ph('heat', 34, 40, 20)],
          middle('cool', 22, 40, 20),
          [ph('heat', 33, 35, 30)]
        ),
      ];
    }
    const freshDevice = name => ({
      name,
      draft: copy(defaults.cool),
      memory: copy(defaults),
      lights: true,
      beeps: true,
      known: true,
      slots: [null, null, null],
      original: {},
      seen: null,
    });
    function fresh() {
      return {
        ...practice(),
        version: 4,
        now: 1410,
        profileId: null,
        profiles: baseProfiles(),
        weekly: ['summer', 'spring', 'summer', '', 'summer', 'winter', 'winter'],
        fallback: 'summer',
        devices: [freshDevice('Bedroom'), freshDevice('Guest room')],
        device: 0,
        link: 'live',
        session: 1,
        revision: 0,
        offset: 0,
        run: null,
        manual: null,
        resume: null,
        alarm: 420,
        wakeOverride: null,
        wakeChoice: null,
        locked: null,
        window: null,
        guard: [360, 480],
        edits: {},
        nap: {
          cap: 90,
          kind: 'duration',
          end: 930,
          fill: true,
          opening: 'custom',
          steps: napOpening(),
          fillMode: 'cool',
          fillT: 22,
          fan: 40,
          tail: false,
          extra: 10,
          tailFan: 80,
          tailTemp: 22,
        },
        presets: [
          {
            name: 'Turbo then cool',
            steps: [ph('turbo', 43, 100, 10), ph('pause', 0, 0, 10), ph('cool', 22, 45, 30)],
          },
          {
            name: 'Warm feet',
            steps: [ph('heat', 33, 50, 15)],
          },
        ],
        auto: {
          enabled: false,
          at: 1350,
          rule: 'fixed',
          before: 480,
          wake: 'alarm',
          fallback: 'skip',
          specific: 420,
          profile: 'summer',
          onlyCharge: false,
          days: [0, 1, 2, 3, 4, 5, 6],
          perDay: {},
          remind: false,
          device: 0,
          skip: null,
        },
        charged: true,
        autoResult: '',
        ticket: null,
        ticketNote: '',
        manualNote: '',
        issue: '',
        reviews: [],
        records: [],
        log: [],
        status: null,
        sheetType: 'Cloud Sheet',
        historyDays: 365,
        tracking: true,
        health: true,
        alarmAccess: true,
        widget: true,
        notifications: true,
        notifyWake: 'warm',
        reminder: false,
        remindAt: 1320,
        remindByProfile: true,
        remindLead: 30,
        theme: 'midnight',
        dayTheme: 'overcast',
        autoTheme: false,
        from: 420,
        to: 1320,
        contrast: false,
        reduce: false,
        largeType: false,
        fahrenheit: false,
        durationWidth: false,
        slot: 3,
        backup: {
          last: 'Wed 20:00',
          count: 330,
          error: '',
          partial: '',
          latest: '',
          parts: 4,
        },
        sim: {
          timer: 'ok',
          ramp: 'ok',
          off: 'normal',
          delivery: 'on',
        },
        seenAt: 1410,
      };
    }
    let s = fresh(),
      ui = {},
      trial = null,
      backupData = null,
      partialData = null,
      queue = null,
      playing = false,
      visit = 0,
      serial = 0,
      trip = 0;
    const device = () => s.devices[s.device],
      online = () => s.link === 'live',
      reporting = () => online() && Math.abs(s.offset) <= 90 && !s.run?.waitReport;
    const findProfile = id => s.profiles.find(p => p.id === id),
      profileOn = i => findProfile(s.weekly[i]) || findProfile(s.fallback) || s.profiles[0];
    const profileAt = t => profileOn(dow(tod(t) < 720 ? t - 1440 : t)),
      chosen = () => findProfile(s.profileId) || profileAt(s.now);
    const wakingDay = t => day(t - 720) + 1;
    const validWakeRule = r =>
      r && r.low >= 0 && r.high < 1440 && r.low < r.high && r.low <= r.usual && r.usual <= r.high;
    function wakeRule(p = chosen(), start = s.now, temporary = s.window) {
      const key = dow(wakingDay(start) * 1440),
        custom = s.wakeRules[key];
      let rule = validWakeRule(custom)
        ? custom
        : {
            low: s.guard[0],
            high: s.guard[1],
            usual: s.guardUsual,
          };
      const global = s.guardOn && validWakeRule(rule),
        guard = p.guarded && p.alarm;
      const range =
        temporary || (global ? [rule.low, rule.high] : guard ? [tod(p.usual - 120), tod(p.usual + 120)] : [0, 1439]);
      return {
        usual: global ? rule.usual : p.usual,
        range,
        global,
        guarded: !!(global || guard || temporary),
        key,
      };
    }
    function allowsSource(source = s.alarmSource) {
      if (!s.alarmAccess || s.alarmRule === 'none' || source === 'calendar') return false;
      if (source === 'unknown') return s.unnamed === 'always';
      return s.alarmRule === 'one' ? s.singleClock === source : s.alarmApps.includes(source);
    }
    const eligible = (t, range, source = s.alarmSource) =>
      Number.isFinite(t) &&
      allowsSource(source) &&
      (range[0] <= range[1] ? t >= range[0] && t <= range[1] : t >= range[0] || t <= range[1]);
    function wakeAccepted(t, start, rule, source = s.alarmSource) {
      if (!eligible(t, rule.range, source)) return false;
      const at = nextAt(start, t);
      return at - start >= 60 && at - start <= 1080 && (!rule.global || day(at) === wakingDay(start));
    }
    const followsAlarm = p => (s.wakeChoice ? s.wakeChoice === 'alarm' : p.alarm || s.guardOn);
    function resolveWake(
      p,
      t = s.now,
      alarm = s.alarm,
      source = s.alarmSource,
      shift = alignmentFor(t, alarm, source)
    ) {
      const rule = wakeRule(p, t);
      if (s.wakeOverride != null) return [nextAt(t, s.wakeOverride), 'Tonight only'];
      if (followsAlarm(p) && wakeAccepted(alarm, t, rule, source)) return [nextAt(t, alarm) + shift, 'Phone alarm'];
      return [rule.global ? wakingDay(t) * 1440 + rule.usual : nextAt(t + 59, rule.usual), 'Profile wake'];
    }
    const traces = new WeakMap();
    function refreshTrace() {
      const x = traces.get(s);
      if (!x) return null;
      if (!x.stop && s.now - x.start >= 25) x.stop = x.start + 25;
      if (x.stop != null && s.now - x.stop >= 15) {
        traces.delete(s);
        return null;
      }
      return x;
    }
    const log = message => {
      const trace = refreshTrace();
      if (trace && trace.stop == null && trace.events.length < 400)
        trace.events.push({
          after: s.now - trace.start,
          message,
        });
      s.log.unshift({
        t: s.now,
        message,
      });
      s.log.length = Math.min(s.log.length, 60);
    };
    const journal = (head, detail = '', tone = 'ok') => {
      s.status = {
        head,
        detail,
        tone,
      };
      log(head + (detail ? ' · ' + detail : ''));
    };
    function normalize(x, p) {
      if (x.mode === 'pause')
        return {
          ...x,
          t: null,
          f: 0,
        };
      let [lo, hi] = temps[x.mode];
      if (x.mode === 'turbo')
        return {
          ...x,
          t: 43,
          f: clamp(round5(x.f), p?.min || 5, p?.max || 100),
        };
      let l = Math.max(lo, p?.tmin ?? lo),
        h = Math.min(hi, p?.tmax ?? hi);
      return {
        ...x,
        t: half(clamp(x.t, l, h)),
        f: clamp(round5(x.f), p?.min || 5, p?.max || 100),
      };
    }
    const phaseNames = {
      start: 'Start',
      mid: 'Middle',
      wake: 'Wake-up',
      after: 'After wake',
      nap: 'Nap',
      quick: 'Preset',
    };
    function stamp(start, blocks, edits = {}, p = null) {
      let at = start;
      return blocks.map((row, i) => {
        let base = normalize(row, p),
          edit = edits[base.key],
          entry = edit
            ? normalize(
                {
                  ...base,
                  ...edit,
                },
                p
              )
            : base;
        let res = {
          ...entry,
          base,
          key: base.key || 'q' + i,
          at,
          until: at + base.d,
          index: i,
        };
        if (entry.paused || entry.mode === 'pause') {
          res.restore = {
            mode: entry.mode,
            f: entry.f,
            t: entry.t,
          };
          res.mode = 'pause';
          res.f = 0;
          res.t = null;
        }
        at = res.until;
        return res;
      });
    }
    function shares(len, n) {
      return Array.from(
        {
          length: n,
        },
        (_, i) => Math.floor(len / n) + (i >= n - (len % n) ? 1 : 0)
      );
    }
    function compile(p, start, wake, edits = {}, continuation = false) {
      const blocks = [];
      let error = '',
        left = Math.max(0, wake - start);
      if (!continuation && left < 60)
        error =
          'A normal night needs at least one hour. Use a nap or the five-minute equipment test for a shorter run.';
      if (left > 1080) error = 'Choose a wake time within the next 18 hours.';
      // As in PlanCompiler, preserve the end of Wake-up, then the beginning of Start.
      const wakePart = p.wake.map(x => ({
          ...x,
        })),
        startPart = p.start.map(x => ({
          ...x,
        }));
      for (let i = wakePart.length - 1; i >= 0; i--) {
        let row = wakePart[i];
        row.d = Math.min(left, row.d);
        left -= row.d;
      }
      for (let row of startPart) {
        row.d = Math.min(left, row.d);
        left -= row.d;
      }
      const add = (phase, x, index) => {
        if (!x.d) return;
        const row = normalize(x, p),
          cap = maxTime(row.mode, row.t, row.f);
        if (!(cap > 0)) {
          error = 'This setting has no valid duration.';
          return;
        }
        for (const [piece, d] of shares(x.d, Math.ceil(x.d / cap)).entries())
          blocks.push({
            ...row,
            d,
            phase,
            key: phase + index + (piece ? '.' + piece : ''),
          });
      };
      startPart.forEach((x, i) => add('start', x, i));
      const mid = p.mid,
        n = Math.min(left, mid.steps),
        lengths = n ? shares(left, n) : [];
      let rise = Math.min(left, mid.rise ?? 40),
        settle = Math.min(left - rise, mid.settle ?? 30);
      let boundaries = mid.quiet
        ? [settle, left - rise]
        : n === 1 && mid.f !== mid.to && mid.mode !== 'turbo'
          ? [Math.floor(left / 2)]
          : [];
      if (n === 1 && left < 2 && !mid.quiet && mid.f !== mid.to && mid.mode !== 'turbo')
        error = 'Allow at least two minutes for a fan change.';
      let position = 0,
        turboUsed = 0;
      for (let i = 0; i < n; i++) {
        const fraction = n === 1 ? 0 : i / (n - 1),
          to = position + lengths[i],
          target = half(mid.t + (mid.tTo - mid.t) * fraction);
        let part = 0;
        while (position < to) {
          const fan = mid.quiet
            ? position < settle
              ? mid.f
              : position >= left - rise
                ? mid.to
                : mid.quietFan
            : n === 1 && boundaries.length && position >= boundaries[0]
              ? mid.to
              : Math.round(mid.f + (mid.to - mid.f) * fraction);
          let end = boundaries.find(b => b > position && b < to) ?? to,
            m = mid.mode;
          if (m === 'turbo' && !p.repeat)
            if (turboUsed >= 10) m = 'heat';
            else end = Math.min(end, position + 10 - turboUsed);
          const t = mid.mode === 'turbo' && m === 'heat' ? Math.min(40, p.tmax) : target,
            d = end - position;
          if (m === 'turbo') turboUsed += d;
          add('mid', ph(m, t, fan, d), i + '-' + m + '-' + part++);
          position = end;
        }
      }
      wakePart.forEach((x, i) => add('wake', x, i));
      p.after.forEach((x, i) => add('after', x, i));
      let stages = stamp(start, blocks, edits, p);
      if (stages.length > 32) error = 'The programme needs more than 32 steps. Reduce the number of phases.';
      if (stages.some(x => x.d > maxTime(x.mode, x.t, x.f)))
        error = 'A step exceeds its time limit. Shorten it or change its settings.';
      if (
        stages.some(
          x =>
            x.mode !== 'pause' &&
            (x.t < temps[x.mode][0] || x.t > temps[x.mode][1] || x.t > p.tmax || x.t < p.tmin || x.f > p.max)
        )
      )
        error = 'A step falls outside this profile’s limits.';
      return {
        type: 'night',
        name: p.name,
        start,
        wake,
        end: stages.at(-1)?.until || wake,
        stages,
        error,
        profile: copy(p),
        edits: copy(edits),
      };
    }
    function suggestedMiddle(p, feel) {
      if (!p || !['Too cold', 'Too hot'].includes(feel)) return null;
      const m = copy(p.mid),
        hot = feel === 'Too hot',
        fan = m.mode === 'cool' || m.mode === 'dry';
      if (m.mode === 'turbo' || m.mode === 'pause') return null;
      const keys = fan ? ['f', 'to', ...(m.quiet ? ['quietFan'] : [])] : ['t', 'tTo'];
      const [min, max] = fan
        ? [p.min, p.max]
        : [Math.max(p.tmin, temps[m.mode][0]), Math.min(p.tmax, temps[m.mode][1])];
      for (const key of keys) {
        m[key] += fan ? (hot ? 10 : -10) : hot ? -1 : 1;
        if (m[key] < min || m[key] > max) return null;
      }
      return m;
    }
    function equipmentPlan() {
      const p = presetPlan({
        name: 'Five-minute test',
        steps: [ph('cool', 22, 30, 1), ph('cool', 22, 30, 2), ph('heat', 30, 30, 2)],
      });
      return {
        ...p,
        test: true,
        source: 'Equipment test',
      };
    }
    function draftPlan(alarm = s.alarm, app = s.alarmSource, shift = alignmentFor(s.now, alarm, app)) {
      const p = chosen(),
        [wake, source] = resolveWake(p, s.now, alarm, app, shift);
      const rule = wakeRule(p);
      return {
        ...prepareNight(p, s.now, wake, s.edits, pendingLimit(p)),
        source,
        locked: rule.global || (s.locked ?? p.protect),
        follow: followsAlarm(p),
        rule,
        needsWake: rule.guarded && source === 'Profile wake',
      };
    }
    // Alarm means the next occurrence the phone currently reports. A later start
    // must not silently turn it into an alarm on a different day.
    const nextNapAlarm = () => (allowsSource() && s.alarm != null ? nextAt(s.now, s.alarm) : null);
    // A slider skip can be restored even after scheduling or reopening a nap.
    // A deliberately empty phase with no original mode stays empty.
    function skippedNapSource(x) {
      if (x?.mode !== 'pause' || !x.skipFrom) return null;
      const { mode, t, f } = x.skipFrom;
      const source = ph(mode, t, f, x.d);
      return mode !== 'pause' && safePhase(source) && (mode !== 'turbo' || f === 100) ? source : null;
    }
    function napPlan(nap = s.nap, start = s.now) {
      const alarm = nap.kind === 'alarm' ? nextNapAlarm() : null;
      const wanted =
        nap.kind === 'end'
          ? nextAt(start, nap.end) - start
          : nap.kind === 'alarm'
            ? Math.max(0, (alarm ?? start) - start)
            : nap.cap;
      const profile = openingAt(nap, start);
      const blocks = [],
        edits = {};
      let remain = wanted;
      const add = (x, i) => {
        const d = Math.min(x.d, remain),
          key = 'n' + i;
        if (d <= 0) return;
        const source = nap.opening === 'custom' ? skippedNapSource(x) : null;
        if (source)
          edits[key] = {
            paused: true,
          };
        blocks.push({
          ...(source || x),
          d,
          phase: 'nap',
          key,
        });
        remain -= d;
      };
      if (nap.opening === 'custom') {
        const opening = nap.steps || napOpening();
        opening.forEach(add);
        if (nap.fill) add(ph(nap.fillMode || 'cool', nap.fillT ?? 22, nap.fan, remain), opening.length);
      } else (profile?.start || []).forEach(add);
      const wake = start + sum(blocks, x => x.d);
      const canTail = nap.opening === 'custom' && wake === start + wanted && wanted > 0;
      if (canTail && nap.tail)
        blocks.push({
          ...ph('cool', nap.tailTemp, nap.tailFan, nap.extra),
          phase: 'after',
          key: 'tail',
        });
      const stages = stamp(start, blocks, edits, profile),
        conflict = uninterrupted(stages);
      return {
        type: 'nap',
        profile,
        name: 'Quick nap',
        napKind: nap.kind,
        source: 'Nap wake',
        fixedNap: nap.kind !== 'duration',
        conflict,
        stages,
        start,
        wake,
        end: stages.at(-1)?.until || wake,
        edits,
        wanted,
        canTail,
        error:
          alarm != null && alarm <= start
            ? 'The next alarm is at or before the start. Choose an earlier start or an end time.'
            : wanted < 1
              ? 'Choose an available alarm or an end time.'
              : wanted > 600
                ? 'Choose a nap ending within ten hours.'
                : nap.opening === 'custom' &&
                    (nap.steps || []).some(x => x.mode === 'turbo' && (x.f !== 100 || x.t !== 43 || x.d > 10))
                  ? 'Nap Turbo runs at 100% for up to 10 minutes.'
                  : !blocks.length
                    ? 'Add an opening or fill the time before waking.'
                    : nap.kind !== 'duration' && remain > 0
                      ? 'The opening ends too early for this wake time. Choose an earlier end or fill to wake.'
                      : stages.length > 32
                        ? 'Choose at most 32 stages.'
                        : conflict
                          ? conflict.message
                          : stages.some(x => x.d > maxTime(x.mode, x.t, x.f))
                            ? 'Shorten this nap or reduce the heat.'
                            : '',
      };
    }
    function presetPlan(preset) {
      const problem = sequenceIssue(preset.steps);
      const stages = stamp(
        s.now,
        preset.steps.map((x, i) => ({
          ...(!x.f ? ph('pause', null, 0, x.d) : x),
          phase: 'quick',
          key: 'q' + i,
        }))
      );
      let end = stages.at(-1)?.until || s.now;
      const conflict = uninterrupted(stages);
      return {
        type: 'preset',
        name: preset.name,
        source: 'Preset',
        start: s.now,
        stages,
        wake: end,
        end,
        conflict,
        edits: {},
        error:
          problem ||
          (conflict
            ? conflict.message
            : stages.length > 32
              ? 'A sequence holds at most 32 steps.'
              : !stages.length || stages.some(x => x.d > maxTime(x.mode, x.t, x.f))
                ? 'Review the duration of each step.'
                : ''),
      };
    }
    const plan = () => s.run || draftPlan(),
      active = (r = s.run, t = s.now) => r?.stages.find(x => x.at <= t && x.until > t),
      original = x => x.restore || x;
    const actual = () => (s.run ? s.run.temp || active() : s.manual);
    const level = x =>
      !x
        ? 'Standby'
        : x.mode === 'pause'
          ? 'No airflow · 0%'
          : names[x.mode] + ' · ' + temp(x.t) + ' · ' + x.f + '% fan';
    const turboTotal = p =>
      sum(
        p.stages.filter(x => x.phase === 'mid' && x.mode === 'turbo'),
        x => x.d
      );
    // Quick controls are stricter than night programmes. A profile opening
    // inherits its cap. Editing a different row never rewrites the Turbo level.
    const shortProgramme = p => p?.type === 'nap' || p?.type === 'preset';
    function turboSetting(p, x) {
      if (!shortProgramme(p) || x.base?.mode !== 'turbo') return null;
      return p.type === 'nap' && p.profile ? x.base.f : 100;
    }
    // Preserve the settings used during elapsed minutes. An edit in the middle of
    // a step must not retroactively count those minutes at the new temperature.
    function completePrefix(r) {
      const end = r.recordedThrough ?? r.start;
      if (end <= r.start) return true;
      const expected = r.elapsedControls || [];
      if (sum(expected, x => x.d) !== end - r.start) return false;
      let at = r.start,
        i = 0,
        read = r.playback || [];
      for (const x of expected) {
        const stop = at + x.d;
        while (at < stop) {
          const value = read[i];
          if (!value || value.at > at || value.at + value.d <= at || value.temporary || differentOutput(x, value))
            return false;
          at = Math.min(stop, value.at + value.d);
          if (at === value.at + value.d) i++;
        }
      }
      return at === end;
    }
    function shortCheck(current, next) {
      if (!shortProgramme(current)) return {};
      const before = copy(current.elapsedControls || []);
      const from = current.recordedThrough ?? current.start;
      const parts = (stages, first, last) =>
        stages.flatMap((x, i) => {
          const at = Math.max(x.at, first),
            d = Math.min(x.until, last) - at;
          return d > 0
            ? [
                {
                  mode: x.mode,
                  t: x.t,
                  f: x.f,
                  d,
                  index: i,
                },
              ]
            : [];
        });
      for (const row of parts(current.stages, from, s.now)) {
        const prior = before.at(-1);
        if (prior?.index === row.index && !differentOutput(prior, row)) prior.d += row.d;
        else before.push(row);
      }
      const future = parts(next.stages, s.now, next.end);
      if (!completePrefix(current)) {
        const first = active(current, from),
          played = parts(current.stages, from, s.now);
        if (
          !first ||
          uninterrupted([
            {
              ...first,
              d: from - current.start,
            },
            ...played,
            ...future,
          ])
        )
          return {
            error: 'Earlier readings are incomplete. The Heat limit cannot be verified. Nothing sent.',
          };
      }
      const seq = [...before, ...future],
        block = uninterrupted(seq);
      if (block) {
        const a = seq[block.first].index,
          b = seq[block.i].index;
        return {
          error:
            (a === b ? 'Step ' + (a + 1) : 'Steps ' + (a + 1) + '–' + (b + 1)) +
            ' would give ' +
            duration(block.minutes) +
            ' of continuous ' +
            names[block.mode] +
            '. The limit at these settings is ' +
            duration(block.limit) +
            '. Nothing sent.',
        };
      }
      return {
        before,
      };
    }
    function keepShortControls(p, check) {
      if (check.before) {
        p.elapsedControls = check.before;
        p.recordedThrough = s.now;
      }
    }
    function editReason(r, x) {
      if (!x) return 'Select a step again.';
      if (r.test) return 'The equipment test uses fixed steps.';
      if (x.spent) return 'The original Turbo has already started. No repeat before ' + hm(x.until) + '.';
      if (x.base.mode === 'pause') return 'This saved step has no airflow. Edit the source programme to change it.';
      if (!s.run) return '';
      if (r.untracked) return 'Tracking is off.';
      if (!online()) return 'Waiting for a report.';
      if (r.temp) return 'The programme resumes at ' + hm(r.temp.until) + '.';
      if (x.until <= s.now) return 'Finished · Step already ended.';
      if (Math.abs(s.offset) > 90) return 'Timer out of sync.';
      if (r.waitReport) return 'Awaiting confirmation.';
      const cur = active(r);
      if (!cur) return 'Waiting for the current step.';
      if (cur.until - s.now <= 1) return 'Step ' + (cur.index + 1) + ' ends at ' + hm(cur.until) + '.';
      return '';
    }
    function reviseRun() {
      if (!s.run) return;
      s.run.revisions.push(snapshotPlan(s.run));
      s.revision++;
    }
    function snapshotPlan(r) {
      return {
        wake: r.wake,
        start: r.start,
        end: r.end,
        stages: r.stages.map(({ mode, f, t, d, at, phase, key }) => ({
          mode,
          f,
          t,
          d,
          at,
          phase,
          key,
        })),
      };
    }
    function setStage(key, change) {
      let r = plan(),
        x = r.stages.find(x => x.key === key),
        reason = editReason(r, x);
      if (reason) return reason;
      const fixed = turboSetting(r, x);
      if (fixed && 'f' in change && change.f !== fixed) return 'Choose 0% or ' + fixed + '% for this Turbo step.';
      const oldEdits = s.run ? s.run.edits : s.edits;
      let edits = copy(oldEdits);
      const prev = edits[key] || {},
        proposed = {
          ...prev,
          ...change,
        };
      const p = r.profile,
        val = normalize(
          {
            ...x.base,
            ...proposed,
          },
          p
        );
      if ('f' in change && quietNow(r) && x.at < r.wake && change.f > stageFanMax(r, x))
        return 'Adjust the quiet limit before raising this fan speed.';
      if ('f' in change && change.f !== val.f) return 'Choose a valid fan speed.';
      if ('t' in change && (change.t !== val.t || x.mode === 'pause' || x.mode === 'turbo'))
        return 'This temperature is unavailable for this step.';
      if (!proposed.paused && x.d > maxTime(val.mode, val.t, val.f))
        return 'This temperature and fan speed would shorten the step.';
      // Compare with the uncapped profile so Quiet cannot mask a genuine edit.
      const unchanged = !proposed.paused && val.mode === x.base.mode && val.f === x.base.f && val.t === x.base.t;
      if (change.reset || unchanged) delete edits[key];
      else edits[key] = proposed;
      const next = limitNight(
        {
          ...r,
          edits,
          stages: stamp(
            r.start,
            r.stages.map(st => st.base),
            edits,
            p
          ),
        },
        r.quietCap ?? null,
        r
      );
      if (next.quietIssue) return next.quietIssue;
      const check = shortCheck(r, next);
      if (check.error) return check.error;
      if (s.run) {
        keepShortControls(s.run, check);
        s.run.edits = edits;
        s.run.stages = next.stages;
        reviseRun();
      } else s.edits = edits;
      rememberStageUndo(x, oldEdits, key);
      log(
        (s.run ? 'Programme confirmed' : 'Tonight only') +
          ' · Step ' +
          (x.index + 1) +
          ' · ' +
          level(plan().stages[x.index])
      );
      return '';
    }
    const uid = () => 'p' + Date.now().toString(36) + ++serial;
    const assigned = id => days.map((n, i) => (profileOn(i).id === id ? n.slice(0, 3) : null)).filter(Boolean);
    // === Engine ===
    function slotWrite(n, data) {
      const d = device(),
        i = n - 1;
      if (!(i in d.original)) d.original[i] = copy(d.slots[i]);
      d.slots[i] = {
        name: data.name,
        plan: snapshotPlan(data),
        profile: data.profile || null,
      };
    }
    function begin(p, why = '') {
      if (!online()) return 'Reconnect the selected BedJet first.';
      if (s.run || s.manual || queue) return 'The BedJet is busy. End the active run first.';
      if (p.error) return p.error;
      if (p.end <= s.now) return 'This programme has already finished.';
      let r = copy(p);
      if (r.type === 'night' && !r.alarmReview && r.stoppedAt == null) {
        const review = currentReview(p);
        if (review && !review.issue) r.alarmReview = copy(review);
      }
      r.device = s.device;
      r.revisions = r.revisions || [snapshotPlan(r)];
      r.id = ++serial;
      r.untracked = false;
      r.events = r.events || [];
      r.events.push({
        at: s.now,
        detail: why || 'Started',
      });
      clearStageUndo();
      s.reminded = false;
      s.startPrompt = null;
      s.run = r;
      s.revision++;
      s.resume = null;
      s.status = null;
      s.offset = 0;
      if (r.type === 'night') {
        slotWrite(s.slot, r);
        if (r.source === 'Phone alarm' && s.alignedAt === r.wake - 1) r.alignedAt = s.alignedAt;
        delete s.alignedAt;
        s.quietPlan = null;
        s.draftReview = null;
        s.edits = {};
        s.wakeOverride = null;
        s.wakeChoice = null;
        s.profileId = null;
        s.locked = null;
      }
      log((why || 'Started') + ' · ' + r.name + ' · Off ' + hm(r.end));
      return '';
    }
    function stopRun(ended = false, save = true) {
      const r = s.run;
      if (!r) return;
      if (r.test && ended && online() && !r.untracked) s.fanCheck = true;
      if (!r.untracked)
        r.events.push({
          at: s.now,
          detail: reporting() ? 'Off confirmed' : 'Planned end · Off unconfirmed',
        });
      clearStageUndo();
      if (!ended && save && eligibleResume(r) && s.now < r.wake)
        s.resume = {
          ...copy(r),
          temp: null,
          stoppedAt: s.now,
          returnSlot: s.slot,
          returnVersion: s.revision + 1,
        };
      else s.resume = null;
      if (s.tracking && !r.untracked && !r.test) {
        const rec = {
          ...snapshotPlan(r),
          profileId: r.profile?.id,
          originalMiddle: r.profile ? copy(r.profile.mid) : null,
          name: r.name,
          type: r.type,
          actualEnd: s.now,
          revisions: copy(r.revisions),
          events: copy(r.events),
          finished: ended,
          elapsed: Math.max(0, s.now - r.start - (r.gap || 0)),
          key: 'r' + ++serial,
        };
        if (r.playback) rec.playback = copy(r.playback);
        if (r.interruptions) rec.interruptions = copy(r.interruptions);
        if (ended) watchEnd(r, rec);
        else rec.endState = reporting() ? 'confirmed' : 'unknown';
        if (r.resumedKey && s.records.some(x => x.key === r.resumedKey))
          s.records.splice(
            s.records.findIndex(x => x.key === r.resumedKey),
            1
          );
        s.records.unshift(rec);
        s.records = s.records.filter(x => day(s.now) - day(x.actualEnd) < 365);
        if (s.resume) {
          s.resume.resumedKey = rec.key;
          s.resume.stoppedAt = s.now;
        }
        if (ended && r.type === 'night' && reporting()) s.recap = rec.key;
      }
      s.run = null;
      s.offset = 0;
      s.revision++;
      log(r.name + (ended ? ' · finished' : ' · stopped'));
    }
    function resumeNight() {
      const offer = remainingOffer();
      if (!offer) return 'This programme can no longer resume.';
      if (!reporting() || s.run || s.manual || queue) return 'Confirm standby on this BedJet first.';
      return begin(offer.r, 'Resumed');
    }
    // A fixed start belongs to its local start date. A relative start follows
    // the night before the wake date, even when the unit starts after midnight.
    function autoPlan(a = s.auto, base = s.now + 1) {
      const p = findProfile(a.profile),
        evening = day(s.now - 720),
        relative = a.rule === 'before';
      if (!p || !a.days.length)
        return {
          error: 'Choose a profile and at least one day.',
        };
      const from = day(base) - (relative ? 1 : 0);
      for (let d = from; d <= from + 9; d++) {
        const weekday = dow(d * 1440);
        if (!a.days.includes(weekday)) continue;
        const override = a.perDay?.[weekday],
          fixed = override?.at ?? a.at,
          before = override?.before ?? a.before;
        const fixedAt = d * 1440 + fixed,
          anchor = relative ? d * 1440 + 720 : fixedAt;
        const tonight = day(anchor - 720) === evening;
        const rule = wakeRule(p, anchor, tonight ? s.window : null),
          window = rule.range;
        let source = 'Profile wake',
          t = rule.usual,
          reason = '',
          follow = false;
        const startFor = minute => (relative ? (d + 1) * 1440 + minute - before : fixedAt);
        if (tonight && s.wakeOverride != null) {
          source = 'Tonight only';
          t = s.wakeOverride;
        } else if (a.wake === 'alarm') {
          follow = true;
          if (s.alarm != null && wakeAccepted(s.alarm, startFor(s.alarm), rule)) {
            source = 'Phone alarm';
            t = s.alarm;
          } else if (a.fallback === 'skip') reason = 'No eligible alarm';
          else if (a.fallback !== 'usual') reason = 'Choose a fallback';
          else source = 'Usual wake · fallback';
        } else if (a.wake === 'specific') {
          t = a.specific;
          source = 'Fixed wake';
        }
        const at = startFor(t);
        if (at < base) continue;
        const wake = relative ? (d + 1) * 1440 + t : nextAt(at, t);
        const key = [a.device, relative ? 'night' : 'date', d].join('/'),
          edits = tonight && p.id === chosen().id ? s.edits : {};
        const p1 = {
          ...prepareNight(p, at, wake, edits, tonight && p.id === chosen().id ? pendingLimit(p) : null),
          source,
          follow,
          rule,
          locked: rule.global || !follow || (tonight ? (s.locked ?? p.protect) : p.protect),
        };
        if (p1.missing?.length) reason = 'Review tonight’s edited stages';
        if (a.onlyCharge && !s.charged) reason = 'Waiting for charge';
        if (a.device !== s.device) reason = 'Another BedJet selected';
        if (!online()) reason = 'BedJet unavailable';
        if (a.skip === key) reason = 'Skipped by you';
        if (
          skipsForNap(a, {
            key,
            at,
          })
        )
          reason = 'Skipped for your nap';
        if (key === s.lastAuto) reason = 'Already handled for this date';
        return {
          at,
          wake,
          key,
          weekday,
          custom: !!override,
          p: p1,
          source,
          window,
          reason: reason || p1.error,
        };
      }
      return {
        error: 'Choose a profile and at least one day.',
      };
    }
    // An edited schedule owns its settings. Keep the default preset change check
    // so an existing job always needs a new review after the preset changes.
    const scheduledSettings = (ticket = s.ticket) => ticket?.custom ?? s.nap;
    function napKey(at = s.ticket?.at ?? s.now, nap = scheduledSettings()) {
      const check =
        nap.kind === 'alarm'
          ? [s.alarm, s.alarmSource, allowsSource(), ...(s.alarmSeconds ? [s.alarmSeconds] : [])]
          : null;
      return JSON.stringify([
        nap,
        s.device,
        s.slot,
        s.revision,
        check,
        openingAt(nap, at),
        ...(nap === s.nap ? [] : [s.nap]),
      ]);
    }
    const needsReview = () => s.ticket && (changedNapOpening(s.ticket) || s.ticket.key !== napKey());
    function ticketIssue() {
      const n = s.ticket;
      if (!n) return '';
      if (changedNapOpening(n)) return 'Opening changed';
      if (n.device !== s.device) return 'BedJet changed';
      if (n.slot !== s.slot) return 'Programme slot changed';
      if (n.revision !== s.revision) return 'Programme changed';
      const movedSeconds = n.alarmSeconds != null && n.alarmSeconds !== (s.alarmSeconds || 0);
      if (
        scheduledSettings(n).kind === 'alarm' &&
        (s.alarm !== n.alarm || movedSeconds || (n.clock && n.clock !== s.alarmSource) || !allowsSource())
      )
        return 'Alarm changed';
      return needsReview() ? 'Preset changed' : '';
    }
    function ticketName() {
      if (!s.ticket) return s.ticketNote || 'No nap scheduled';
      return needsReview()
        ? 'Needs review · ' + ticketIssue().toLowerCase()
        : dh(s.ticket.at) + ' · ' + duration(s.ticket.length);
    }
    function scheduleNap(at, skip = null, draft = s.nap) {
      if (!Number.isInteger(at) || at <= s.now) return 'Choose a start in the future.';
      const nap = draft === s.nap || JSON.stringify(draft) === JSON.stringify(s.nap) ? s.nap : copy(draft);
      const p = napPlan(nap, at);
      if (p.error) return p.error;
      const collision = napConflict(at, p);
      if (collision && skip !== napGrant(collision)) return 'Review the overlapping Auto-start first.';
      releaseNapSkip();
      if (collision) saveNapSkips(collision, at);
      s.ticket = {
        at,
        key: napKey(at, nap),
        ...(nap !== s.nap
          ? {
              custom: nap,
            }
          : {}),
        ...(nap.opening === '@start'
          ? {
              reviewedOpening: p.profile.id,
            }
          : {}),
        length: p.wake - at,
        off: p.end,
        fan: nap.fan,
        device: s.device,
        slot: s.slot,
        revision: s.revision,
        alarm: s.alarm,
        clock: s.alarmSource,
        ...(nap.kind === 'alarm'
          ? {
              alarmSeconds: s.alarmSeconds || 0,
            }
          : {}),
        preview: snapshotPlan(p),
        skips: napGrant(collision) ?? null,
      };
      s.ticketNote = '';
      return '';
    }
    function dispatchNap() {
      if (!s.ticket) return;
      if (s.now < s.ticket.at) return;
      const p = napPlan(scheduledSettings(), s.ticket.at),
        collision = napConflict(s.ticket.at, p);
      let reason = needsReview()
        ? ticketIssue()
        : collision && !allNapSkips(s.auto, collision)
          ? 'Auto-start changed'
          : s.now > s.ticket.at || s.sim.delivery === 'late'
            ? 'Arrived late'
            : s.run || s.manual || s.sim.delivery === 'busy'
              ? 'BedJet busy'
              : !online()
                ? 'BedJet unavailable'
                : begin(
                    {
                      ...p,
                      name: 'Scheduled nap',
                      fixedNap: true,
                    },
                    'Scheduled nap'
                  );
      s.ticketNote = (reason ? 'Skipped · ' + reason : 'Nap started') + ' · ' + hm(s.now);
      s.deliveryHistory = [
        {
          at: s.now,
          due: s.ticket.at,
          device: s.ticket.device,
          label: s.ticketNote,
          reason,
        },
        ...(s.deliveryHistory || []),
      ].slice(0, 8);
      s.ticket = null;
      s.sim.delivery = 'on';
      journal(
        s.ticketNote,
        reason ? 'No retry scheduled.' : 'The saved nap was current and on time.',
        reason ? 'warn' : 'ok'
      );
    }
    function addAlert(label) {
      s.alerts.unshift({
        at: s.now,
        label,
      });
      s.alerts = s.alerts.slice(0, 30);
    }
    // Capture the minute that just elapsed, before the simulated clock enters the next one.
    // Store only changes in the device report. Leave unconfirmed intervals empty.
    function recordElapsedMinute(r) {
      if (!s.tracking || r.test || r.untracked) return;
      const readings = (r.playback ??= []);
      if (!reporting()) return;
      const x = actual(),
        prior = readings.at(-1),
        temporary = !!r.temp;
      if (!x) return;
      if (prior && prior.at + prior.d === s.now && prior.temporary === temporary && !differentOutput(prior, x))
        prior.d++;
      else
        readings.push({
          at: s.now,
          d: 1,
          mode: x.mode,
          f: x.f,
          t: x.t,
          temporary,
        });
    }
    function stepClock(amount) {
      const target = s.now + clamp(Math.round(amount), 0, 2880);
      // Visit each minute so jumping past wake, delivery or Off has the same effects as normal playback.
      while (s.now < target) {
        if (s.run) recordElapsedMinute(s.run);
        s.now++;
        refreshTrace();
        if (online()) {
          s.seenAt = s.now;
          device().seen = s.now;
        }
        if (s.napSkip && s.now > (s.napSkip.last ?? s.napSkip.at)) s.napSkip = null;
        if (s.resume && !resumeAvailable(s.resume)) {
          if (s.now >= resumeExpiry(s.resume)) log('Resume window ended · ' + hm(s.now));
          s.resume = null;
        }
        let r = s.run;
        if (r) {
          if (r.temp?.sequence && s.now < r.temp.until) {
            const n = r.temp.sequence.find(x => x.at === s.now);
            if (n) {
              Object.assign(r.temp, {
                mode: n.mode,
                t: n.t,
                f: n.f,
              });
              log('Boost · ' + level(n));
            }
          }
          if (r.temp && s.now >= r.temp.until) finishTemporary();
          if (s.now === r.wake && r.quietCap) {
            const detail = 'Quiet ended · scheduled fan speeds restored';
            r.quietCap = null;
            r.events.push({
              at: s.now,
              detail,
            });
            log(detail);
          }
          if (s.now === r.wake && s.notifications && !r.untracked && r.type !== 'preset') {
            s.wakePrompt = makeWakePrompt(r.name, s.now);
            addAlert('Wake · ' + r.name);
          }
          if (s.now >= r.end) {
            let n = r.name,
              unt = r.untracked,
              confirmed = reporting();
            stopRun(true);
            journal(
              n + ' ended',
              unt
                ? 'The programme reached its end.'
                : confirmed
                  ? 'Off confirmed at ' + hm(s.now)
                  : 'Planned end reached. Check standby to confirm.',
              confirmed ? 'ok' : 'warn'
            );
          } else if (!r.temp && active(r)?.at === s.now)
            log('Step ' + (active(r).index + 1) + ' · ' + level(active(r)));
        }
        if (s.manual && s.manual.end <= s.now) {
          cancelFan();
          s.manual = null;
          journal('Timer finished', online() ? 'Standby · ' + hm(s.now) : 'Reconnect to confirm the current mode.');
        }
        if (s.wakePrompt && s.now >= s.wakePrompt.at + 60) s.wakePrompt = null;
        if (tod(s.now) === 720) {
          delete s.alignedAt;
          s.quietPlan = null;
          s.draftReview = null;
          s.ignoredAlarm = null;
          s.profileId = null;
          s.locked = null;
          s.edits = {};
          s.wakeOverride = null;
          s.wakeChoice = null;
          s.window = null;
        }
        if (s.reminder || s.reminded) checkBedReminder();
        if (s.ticket && s.now >= s.ticket.at + (s.sim.delivery === 'late' ? 1 : 0)) dispatchNap();
        if (s.auto.enabled) {
          const a = autoPlan(s.auto, s.now);
          if (s.auto.remind || s.startPrompt) checkAutoReminder(a);
          if (a.at === s.now && s.lastAuto !== a.key) {
            let fail = a.reason || begin(a.p, 'Automatic start');
            s.lastAuto = a.key;
            s.autoResult = (fail ? 'Skipped · ' + fail : 'Started ' + a.p.name) + ' · ' + dh(s.now);
            journal(s.autoResult, '', fail ? 'warn' : 'ok');
          }
        }
      }
    }
    function nextEvent() {
      let events = [
        s.run?.end,
        s.run?.temp?.until,
        ...(s.run?.temp?.sequence || []).map(x => x.until),
        active()?.until,
        s.manual?.end,
        s.ticket?.at,
        s.auto.enabled ? autoPlan(s.auto, s.now + 1).at : null,
      ];
      const valid = events.filter(x => x > s.now);
      return valid.length ? Math.min(...valid) - s.now : 30;
    }
    function timerEvidence(req, rep) {
      if (
        !rep ||
        !rep.fresh ||
        rep.order <= req.order ||
        rep.time < req.time ||
        rep.device !== req.device ||
        rep.session !== req.session ||
        rep.mode !== req.mode ||
        !rep.manual ||
        !rep.match
      )
        return false;
      // Absolute timestamps avoid a fractional millisecond rounding a whole second down.
      if (!Number.isSafeInteger(rep.seconds) || rep.seconds <= 0 || rep.seconds > req.seconds) return false;
      const counted = req.seconds - rep.seconds;
      return rep.time >= req.time + Math.max(0, counted - 5) * 1000 && rep.time < req.time + (counted + 1) * 1000;
    }
    function verifyTimer(x, test = 'ok', time = 0) {
      const req = {
        device: s.device,
        session: s.session,
        mode: x.mode,
        seconds: x.d * 60,
        time,
        order: 2,
      };
      let rep = {
        ...req,
        fresh: true,
        order: 3,
        manual: true,
        match: true,
      };
      if (test === 'old') {
        rep.order = 1;
        rep.time = time - 1;
      }
      if (test === 'extra') rep.seconds += 120;
      if (test === 'old60') {
        rep.seconds = 3600;
        rep.order = 1;
      }
      if (test === 'short') rep.seconds = Math.max(0, req.seconds - 180);
      if (test === 'count') {
        rep.time = time + 12000;
        rep.seconds -= 12;
      }
      if (test === 'stale') rep.session--;
      if (test === 'none') rep = null;
      return {
        ok: timerEvidence(req, rep),
        req,
        rep,
      };
    }
    // Mirror FanRamp.between. One manual target is accepted on release before optional hardware-style ramping.
    function fanPoints(from, to) {
      if (![from, to].every(v => Number.isInteger(v) && v >= 5 && v <= 100 && v % 5 === 0))
        throw Error('Invalid simulation fan level');
      let current = from / 5 - 1,
        target = to / 5 - 1,
        ms = 0,
        up = target > current,
        points = [];
      if (Math.abs(target - current) <= 1)
        return [
          {
            f: to,
            ms: 0,
          },
        ];
      while (current !== target) {
        const left = Math.abs(target - current),
          stride = up && current >= 13 ? 2 : 3,
          count = left === stride + 1 ? 2 : Math.min(left, stride);
        for (let i = 0; i < count; i++) {
          ms += !up ? 250 : current < 7 ? 125 : current < 10 ? (current === 9 ? 334 : 333) : current < 13 ? 500 : 750;
          current += up ? 1 : -1;
        }
        points.push({
          ms,
          f: 5 * (current + 1),
        });
      }
      return points;
    }
    let changingFan = null,
      showFanProgress = () => {};
    function cancelFan() {
      if (!changingFan) return;
      clearTimeout(changingFan.timer);
      changingFan = null;
    }
    function sendFan(m, target, remember = false) {
      cancelFan();
      const current = m.f;
      if (!s.gradual || m.mode === 'turbo' || Math.abs(current - target) <= 5) {
        m.f = target;
        return false;
      }
      const points = fanPoints(current, target),
        owner = s;
      const q = (changingFan = {
        m,
        owner,
        target,
        remember,
        previous: current,
        temperature: m.t,
        start: performance.now(),
      });
      journal('Fan target · ' + target + '%', 'Gradual change from ' + current + '% · Off ' + hm(m.end));
      let index = 0;
      function next() {
        if (q !== changingFan) return;
        if (
          s !== owner ||
          m !== s.manual ||
          m.session !== s.session ||
          s.device !== m.device ||
          m.f !== q.previous ||
          !online() ||
          !m.verified ||
          queue ||
          m.t !== q.temperature ||
          !s.gradual ||
          s.now >= m.end
        ) {
          cancelFan();
          return;
        }
        const point = points[index++];
        m.f = point.f;
        q.previous = m.f;
        if (index === points.length) {
          changingFan = null;
          if (q.remember) rememberControl(m, 'f', m.f);
          journal('Fan confirmed', m.f + '% · Off ' + hm(m.end));
        } else q.timer = setTimeout(next, Math.max(180, points[index].ms - (performance.now() - q.start)));
        showFanProgress();
      }
      q.timer = setTimeout(next, points[0].ms);
      return true;
    }
    function startMode(x, source = 'Remote', test = s.sim.timer) {
      if (!online()) return 'Reconnect to send a new command.';
      if (s.run) return 'End the current programme or choose a temporary action.';
      if (!x || !temps[x.mode] || x.mode === 'pause' || x.d < 1 || x.d > maxTime(x.mode, x.t, x.f))
        return 'Check the mode and duration.';
      cancelFan();
      const t = s.now;
      let initial = copy(device().memory[x.mode]);
      if (s.manual?.mode === x.mode && s.manual.verified) initial.f = s.manual.f;
      const check = verifyTimer(x, test, performance.now());
      let r = {
        ...initial,
        start: t,
        wanted: copy(x),
        d: x.d,
        check,
        source,
        verified: check.ok,
        reported: check.rep?.seconds ?? null,
        session: s.session,
        device: s.device,
      };
      log(names[x.mode] + ' mode confirmed');
      log('Timer requested · ' + duration(x.d));
      const actualDuration = check.ok ? x.d : check.rep?.seconds ? Math.ceil(check.rep.seconds / 60) : initial.d;
      r.end = t + actualDuration;
      if (!check.ok)
        journal(
          names[x.mode] + ' confirmed · timer unverified',
          'Requested ' +
            duration(x.d) +
            '. ' +
            (check.rep
              ? secTime(check.rep.seconds) +
                ' reported' +
                (check.rep.order <= check.req.order ? ' before the timer write.' : '.')
              : 'No report arrived.') +
            ' Further adjustments stopped.',
          'warn'
        );
      else {
        log('Timer confirmed · ' + hm(r.end));
        r.t = x.t;
        log('Target · ' + temp(x.t));
        if (x.mode === 'cool' && s.sim.ramp === 'interrupt' && x.f >= 55) {
          r.f = 55;
          journal('Fan stopped at 55%', 'The timer was set first. Off is still due at ' + hm(r.end) + '.', 'warn');
        } else if (x.mode === 'cool' && s.sim.ramp === 'jump') {
          r.f = 50;
          r.end += 20;
          r.reported = (x.d + 20) * 60;
          r.verified = false;
          journal('Timer changed during ramp', 'Fan changes stopped. Check the new countdown.', 'warn');
        } else if (!sendFan(r, x.f)) {
          log('Fan confirmed · ' + x.f + '%');
          journal(names[x.mode] + ' and timer confirmed', source + ' · Off at ' + hm(r.end));
        }
      }
      carryOffer();
      s.manual = r;
      s.revision++;
      return '';
    }
    function freshRead() {
      if (!online()) return;
      const m = s.manual;
      if (m && !m.verified) {
        const elapsed = 60 * (s.now - (m.timerAt ?? m.start));
        const rep = {
          ...m.check.req,
          order: 4,
          time: m.check.req.time + elapsed * 1000,
          seconds: 60 * (m.end - s.now),
          device: s.device,
          session: s.session,
          fresh: true,
          manual: true,
          match: true,
        };
        m.reported = rep.seconds;
        m.verified = timerEvidence(m.check.req, rep);
        journal(
          m.verified ? 'Timer now confirmed' : 'Timer still unverified',
          'Fresh reading · ' + secTime(rep.seconds) + ' left. No commands resent.',
          m.verified ? 'ok' : 'warn'
        );
      } else {
        s.offset = 0;
        if (s.run?.waitReport && !acceptReturn(s.run, returnReading())) {
          journal('Return still unconfirmed', 'Check the current unit and step.', 'warn');
          return;
        }
        noteStandby();
        journal('Fresh reading received', level(actual()));
      }
    }
    function changeTimer(minutes, source, relative = true, report = s.sim.timer) {
      const r = s.manual;
      if (!r || r.device !== s.device || !online() || queue || s.run) return 'A live manual mode is required.';
      if (r.mode === 'turbo') return 'The Turbo countdown cannot be changed during a run.';
      if (!Number.isSafeInteger(minutes) || minutes < 1 || minutes > maxTime(r.mode, r.t, r.f))
        return 'Review the time for these settings.';
      const request = ph(r.mode, r.t, r.f, minutes),
        check = verifyTimer(request, report, performance.now());
      log('Timer only · ' + duration(minutes) + ' requested');
      // A timer edit never re-selects a mode or replays a temperature or fan adjustment.
      const previousEnd = r.end,
        reported = check.rep?.seconds ?? null;
      Object.assign(r, {
        timerAt: s.now,
        d: minutes,
        source,
        session: s.session,
        unlinked: false,
        check,
        wanted: request,
        verified: check.ok,
        reported,
      });
      const fromUnit =
        check.rep?.fresh && check.rep.session === s.session && check.rep.order > check.req.order && reported > 0;
      r.end = check.ok ? s.now + minutes : fromUnit ? s.now + Math.ceil(reported / 60) : previousEnd;
      if (check.ok) {
        journal('Timer confirmed', 'Off ' + hm(r.end) + ' · ' + level(r));
        if (relative) rememberControl(r, 'd', minutes);
      } else {
        cancelFan();
        const reason = check.rep
          ? secTime(reported) + ' reported' + (check.rep.order < check.req.order ? ' before the write.' : '.')
          : 'No report arrived.';
        journal(
          'Timer unverified',
          reason + ' Mode, temperature and fan unchanged. Check the current countdown.',
          'warn'
        );
      }
      carryOffer();
      s.revision++;
      return '';
    }
    function powerDown() {
      cancelFan();
      if (s.run) stopRun(false, true);
      carryOffer();
      s.manual = null;
      s.revision++;
      s.offset = 0;
      s.wakePrompt = null;
      journal('Off confirmed', 'The BedJet is in standby.');
    }
    function pendingReason(q, now) {
      if (!q?.intent) return 'No follow-up requested.';
      if (!Number.isFinite(q.tap) || !Number.isFinite(now) || now < q.tap || now >= q.tap + 2000)
        return 'The two-second window expired.';
      if (q.visit !== visit || ui.page !== 'remote') return 'You left Remote.';
      if (q.device !== s.device || q.session !== s.session || !online()) return 'The BedJet or connection changed.';
      if (q.revision !== s.revision || q.ticket !== trip) return 'A newer command took priority.';
      if (s.run || s.manual || s.offset || !q.standby) return 'Fresh standby was not confirmed.';
      return '';
    }
    function abandon(reason) {
      if (!queue) return;
      const x = queue.intent;
      clearTimeout(queue.timer);
      queue = null;
      trip++;
      if (x) journal(names[x.mode] + ' was not sent', reason + ' Tap again if needed.', 'warn');
    }
    function releaseQueue(now = performance.now()) {
      const q = queue;
      if (!q) return;
      if (!q.standby && q.device === s.device && q.session === s.session && online() && q.revision === s.revision) {
        powerDown();
        q.standby = true;
        q.revision = s.revision;
      }
      clearTimeout(q.timer);
      if (!q.intent) {
        queue = null;
        return;
      }
      const reason = pendingReason(q, now);
      if (reason) abandon(reason);
      else {
        queue = null;
        startMode(q.intent, 'After Off');
      }
    }
    function requestOff() {
      if (!online()) return 'Reconnect to request Off.';
      cancelFan();
      abandon('Off took priority.');
      if (ui.page !== 'remote' || s.run) {
        powerDown();
        return '';
      }
      const q = (queue = {
        visit,
        session: s.session,
        device: s.device,
        revision: s.revision,
        ticket: ++trip,
        standby: false,
        intent: null,
      });
      const hold = s.sim.off === 'hold';
      journal('Turning off…', hold ? 'Test queue held. Tap a mode or finish Off.' : 'Waiting for standby.');
      if (!hold)
        q.timer = setTimeout(() => {
          if (queue === q) {
            releaseQueue();
            render();
          }
        }, 900);
      return '';
    }
    function follow(x) {
      if (!queue) return;
      queue.intent = copy(x);
      queue.tap = performance.now();
      journal('After Off · ' + names[x.mode], 'A fresh standby report is required before sending.');
    }
    function leaveRemote() {
      if (queue) {
        const old = queue.intent;
        queue.intent = null;
        releaseQueue();
        if (old) journal(names[old.mode] + ' was not sent', 'You left Remote. Off kept priority.', 'warn');
      }
      visit++;
    }
    function connection(link) {
      cancelFan();
      if (queue) abandon('Connection changed.');
      if (online()) device().seen = s.now;
      clearStageUndo();
      s.link = link;
      s.session++;
      s.offset = 0;
      if (s.manual && s.manual.session !== s.session) {
        s.manual.verified = false;
        s.manual.unlinked = true;
      }
      if (online()) {
        device().seen = s.now;
        s.seenAt = s.now;
        if (s.run?.waitReport) acceptReturn(s.run, returnReading());
        noteStandby();
        journal(
          'Connected to ' + device().name,
          level(actual()) + ' · No draft sent.' + (s.manual ? ' Check the timer for this session.' : ''),
          s.manual ? 'warn' : 'ok'
        );
      } else
        journal(
          link === 'released' ? 'Released for another phone' : 'Connection lost',
          'Last report at ' + hm(device().seen ?? s.now) + '. Reconnect for the current mode.',
          'warn'
        );
    }
    // === Night tools ===
    // Tonight-only controls use the same compiled stages as the simulator. A limit is
    // kept separately from profile defaults and one-off edits so it can be removed.
    const sameNight = p => p?.profileId === chosen().id && p.device === s.device && p.evening === day(s.now - 720);
    const tonightKey = () => ({
      profileId: chosen().id,
      device: s.device,
      evening: day(s.now - 720),
    });
    const pendingLimit = p => (sameNight(s.quietPlan) && p.id === s.quietPlan.profileId ? s.quietPlan.cap : null);
    const quietNow = p => (p?.type === 'night' && s.now < p.wake ? (p.quietCap ?? null) : null);
    const fanBefore = x => x.beforeQuiet ?? x.f;
    const stageFanMax = (p, x) =>
      x && x.at < p.wake && quietNow(p) ? Math.min(p.quietCap, p.profile?.max || 100) : p.profile?.max || 100;
    const inQuietHours = (p, x) => x.at < p.wake && x.until > s.now && x.mode !== 'pause';
    function limitNight(p, cap, previous = p) {
      if (p.type !== 'night') return p;
      p = preserveGaps(p, previous);
      if (cap == null && !previous.quietCap && !previous.stages.some(x => x.beforeQuiet != null)) return p;
      let issue = '';
      if (cap != null && (!Number.isInteger(cap) || cap % 5 !== 0 || cap < p.profile.min || cap > p.profile.max))
        issue = 'Choose a limit within this profile’s fan range.';
      const stages = p.stages.map(x => {
        // Retain completed steps in a revised programme. Never apply a ceiling to zero fan or After wake.
        if (x.until <= s.now) {
          const old = previous.stages.find(y => y.key === x.key && y.at === x.at && y.until === x.until);
          if (old) return old;
        }
        const next = {
          ...x,
          f: fanBefore(x),
        };
        delete next.beforeQuiet;
        if (cap != null && inQuietHours(p, next) && next.f > cap) {
          next.beforeQuiet = next.f;
          next.f = cap;
          if (!issue && next.d > maxTime(next.mode, next.t, next.f))
            issue =
              'Step ' +
              (next.index + 1) +
              ' would exceed its ' +
              names[next.mode] +
              ' timer at ' +
              cap +
              '%. Choose a higher fan limit.';
        }
        return next;
      });
      return {
        ...p,
        stages,
        quietCap: cap,
        quietIssue: issue,
        error: p.error || issue,
      };
    }
    // All routes that start or confirm a new night use the same preview calculation.
    function prepareNight(p, start, wake, edits, cap) {
      return checkDraftEdits(limitNight(compile(p, start, wake, edits), cap));
    }
    function missingStageEdits(p) {
      const available = new Set(p.stages.map(x => x.key));
      return Object.keys(p.edits || {}).filter(k => !available.has(k));
    }
    function checkDraftEdits(p) {
      const missing = missingStageEdits(p);
      if (!missing.length) return p;
      const skipped = missing.some(k => p.edits[k].paused);
      const detail = skipped ? 'a 0% step' : 'an edited step';
      return {
        ...p,
        missing,
        error:
          p.error ||
          'This wake time leaves no room for ' + detail + '. Choose a later wake or review the missing edits.',
      };
    }
    const reviewSignature = p =>
      JSON.stringify([
        p.start,
        p.wake,
        p.end,
        p.quietCap ?? null,
        p.stages.map(x => [x.key, x.at, x.until, x.mode, x.t, x.f]),
        missingStageEdits(p),
      ]);
    function reviewAlarm(t, source = s.alarmSource, shift = alignmentFor(s.run?.start ?? s.now, t, source)) {
      const r = s.run;
      if ((r && r.type !== 'night') || s.manual)
        return {
          message: 'Sample alarm updated',
        };
      const before = r || draftPlan();
      const hold = message => ({
        before,
        after: before,
        message,
        held: true,
      });
      if (!r) {
        const after = draftPlan(t, source, shift);
        return {
          before,
          after,
          message: after.wake === before.wake ? 'Wake stays at ' + hm(before.wake) : 'Wake moved to ' + hm(after.wake),
          held: after.source !== 'Phone alarm',
        };
      }
      if (r.locked || !(r.follow ?? (r.profile.alarm && r.source === 'Phone alarm')))
        return hold('Wake stays fixed at ' + hm(r.wake));
      if (!wakeAccepted(t, r.start, r.rule || wakeRule(r.profile, r.start), source))
        return hold('Alarm unavailable or outside the window. Wake stays at ' + hm(r.wake));
      const wake = nextAt(r.start, t) + shift;
      if (wake === r.wake)
        return {
          before,
          after: r,
          message: 'Wake unchanged',
        };
      if (!reporting() || r.temp || r.untracked)
        return {
          ...hold('Review the new wake when the programme is confirmed.'),
          pending: true,
        };
      const n = limitNight(reflowMiddle(r, wake), r.quietCap ?? null, r);
      const tooLate = s.now >= Math.min(wake, r.wake) - sum(r.profile.wake, x => x.d);
      if (tooLate) return hold('Wake unchanged. The wake-up steps are too close or have started.');
      if (n.quietIssue) return hold('Wake unchanged. ' + n.quietIssue);
      if (missingStageEdits(n).some(k => n.edits[k].paused))
        return hold('Wake unchanged. This move would remove a 0% step.');
      if (n.error || missingStageEdits(n).length) return hold('Wake unchanged. Review the timing and edited stages.');
      return {
        before,
        after: {
          ...r,
          ...n,
          source: 'Phone alarm',
        },
        message: 'Wake moved to ' + hm(wake),
      };
    }
    function changeSummary(change, t) {
      const { before, after, held, message } = change;
      if (!before || !after) return null;
      const stage = x => ({
        index: x.index,
        at: x.at,
        until: x.until,
        phase: x.phase,
        mode: x.mode,
        t: x.t,
        f: x.f,
        key: x.key,
      });
      const rows = [],
        edits = Object.keys(before.edits || {});
      for (const x of before.stages) {
        const y = after.stages.find(z => z.key === x.key),
          edited = edits.includes(x.key);
        if (edited || !y || x.at !== y.at || x.until !== y.until || x.mode !== y.mode || x.t !== y.t || x.f !== y.f)
          rows.push({
            old: stage(x),
            next: y ? stage(y) : null,
            edited,
            kept: edited && !!y && x.mode === y.mode && x.t === y.t && x.f === y.f,
          });
      }
      for (const y of after.stages)
        if (!before.stages.some(x => x.key === y.key)) {
          const restored = edits.includes(y.key);
          rows.push({
            old: null,
            next: stage(y),
            edited: restored,
            kept: restored,
          });
        }
      return {
        at: s.now,
        alarm: t,
        message,
        held: !!held,
        from: before.wake,
        wake: after.wake,
        oldEnd: before.end,
        end: after.end,
        source: after.source,
        cap: quietNow(after),
        signature: reviewSignature(after),
        issue: after.error || '',
        rows,
        kept: rows.filter(q => q.kept).length,
        edits: edits.length,
      };
    }
    function moveAlarm(
      t,
      source = s.alarmSource,
      seconds = t === s.alarm && source === s.alarmSource ? s.alarmSeconds || 0 : 0,
      shift = alignmentFor(s.run?.start ?? s.now, t, source)
    ) {
      if (!seconds || !Number.isInteger(t)) shift = 0;
      const change = reviewAlarm(t, source, shift),
        review = changeSummary(change, t);
      if (shift && !alignmentAllowed(t, source, change)) return 'Review the return time before changing the alarm.';
      if (t != null && seconds) s.alarmSeconds = seconds;
      else delete s.alarmSeconds;
      s.alarm = t;
      s.alarmSource = source;
      if (review && s.run) {
        if (change.after !== change.before) {
          Object.assign(s.run, change.after);
          reviseRun();
          s.run.events.push({
            at: s.now,
            detail: change.message,
          });
          log(change.message + ' · edits retained');
        }
        s.run.pendingWake = change.pending
          ? {
              run: s.run.id,
              device: s.device,
              t,
              source,
              at: s.now,
              wake: s.run.wake,
            }
          : null;
        s.run.alarmReview = review;
      } else if (review)
        s.draftReview = {
          ...tonightKey(),
          review,
        };
      // The reflow above may carry the previous occurrence. Only this choice survives.
      const place = s.run || s;
      if (shift) place.alignedAt = nextAt(s.run?.start ?? s.now, t);
      else delete place.alignedAt;
      return change.message;
    }
    function currentReview(p) {
      if (s.run) return s.run.alarmReview;
      const saved = s.draftReview;
      if (
        p.type === 'night' &&
        sameNight(saved) &&
        p.profile.id === saved.profileId &&
        p.wake === saved.review.wake &&
        p.end === saved.review.end
      )
        return saved.review;
    }
    // Show the temporary mode or Boost sequence only until its return point.
    // The programmed steps never move to accommodate a temporary action.
    function forecastStages(p) {
      const temp = p.temp;
      if (!temp) return p.stages;
      const from = temp.sequence?.[0]?.at ?? temp.at ?? temp.until - temp.d;
      if (!Number.isFinite(from) || from >= temp.until) return p.stages;
      const opening = p.stages
        .filter(x => x.at < from)
        .map(x =>
          x.until <= from
            ? x
            : {
                ...x,
                until: from,
              }
        );
      const overlay = (temp.sequence || [temp])
        .map((x, i) => ({
          ...x,
          at: x.at ?? from,
          until: Math.min(x.until, temp.until),
          temporary: true,
          index: i,
          boost: !!temp.sequence,
        }))
        .filter(x => x.until > x.at);
      const remaining = p.stages
        .filter(x => x.until > temp.until)
        .map(x =>
          x.at >= temp.until
            ? x
            : {
                ...(x.mode === 'turbo' ? forcedGap(x) : x),
                at: temp.until,
              }
        );
      return [...opening, ...overlay, ...remaining];
    }
    const differentOutput = (x, y) => y.mode !== x.mode || y.f !== x.f || y.t !== x.t;
    const nextOutput = (p, x, stages = forecastStages(p)) => stages.find(y => y.at >= x.until && differentOutput(x, y));
    function rehearsalPoint(p, t) {
      const stages = forecastStages(p),
        x = stages.find(x => x.at <= t && t < x.until);
      if (!x)
        return {
          off: true,
          time: p.end,
          next: null,
        };
      return {
        time: t,
        x,
        next: nextOutput(p, x, stages),
        off: false,
      };
    }
    function nextOutputTime(p = s.run) {
      if (!p) return null;
      return rehearsalPoint(p, s.now).next?.at ?? p.end;
    }
    function nextSilent(p, at = Math.max(p.start, s.now)) {
      return forecastStages(p).find(x => x.until > at && x.mode === 'pause');
    }
    // === Storage ===
    const STORE = 'nocturne.demo.night.v1',
      SNAP = 'nocturne.demo.backup.v1';
    let canSave = true,
      nightConflict = false,
      lastSaved = null,
      lastBackup = null;
    const lastSettings = new WeakMap();
    // An example is never a writer. A previously opened simulator
    // must not replace a more recent night or full copy when it becomes hidden.
    function newerLocal(includeBackup = false) {
      if (nightConflict) return true;
      try {
        if (localStorage.getItem(STORE) !== lastSaved || (includeBackup && localStorage.getItem(SNAP) !== lastBackup)) {
          nightConflict = true;
          canSave = false;
        }
      } catch {
        canSave = false;
      }
      return nightConflict;
    }
    function persist() {
      captureSettings();
      if (trial || newerLocal()) return;
      try {
        const next = JSON.stringify({
          s,
          serial,
        });
        if (next !== lastSaved) {
          localStorage.setItem(STORE, next);
          lastSaved = next;
        }
        canSave = true;
      } catch {
        canSave = false;
      }
    }
    // Only update unchanged samples from the earlier browser preview. Keep the user's
    // ordering, stars, live programmes and any staged or scheduled customisations.
    function fillPreviewOptions() {
      s.auto.perDay ??= {};
      s.remindByProfile ??= false;
      s.remindLead ??= 30;
      if (s.reminded === true) s.reminded = false;
      // Older custom naps used a fixed 32°C Heat phase tied to the configured fan.
      const edited =
        s.ticket || s.nap.fan !== 40 || s.nap.cap !== 90 || s.nap.kind !== 'duration' || s.nap.tail || !s.nap.fill;
      s.nap.steps ??= edited ? [ph('turbo', 43, 100, 10), ph('heat', 32, s.nap.fan, 30)] : napOpening();
      s.nap.fillMode ??= 'cool';
      s.nap.fillT ??= 22;
    }
    function upgradeExamples() {
      const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
      const previous = copy(localSettings(s)),
        protectedIds = new Set([
          s.run?.profileId,
          s.resume?.profileId,
          s.run?.profile?.id,
          s.resume?.profile?.id,
          s.ticket && s.nap.opening,
          s.ticket?.custom?.opening,
          s.auto.enabled && s.auto.profile,
          Object.keys(s.edits).length && chosen().id,
        ]);
      const current = baseProfiles();
      s.profiles = s.profiles.map(p => {
        const refreshed = current.find(c => c.id === p.id);
        if (!refreshed || protectedIds.has(p.id)) return p;
        refreshed.star = p.star;
        const old = copy(refreshed);
        delete old.guarded;
        delete old.season;
        delete old.mid.settle;
        delete old.mid.rise;
        if (p.id === 'summer') old.min = 20;
        if (p.id === 'warm') old.usual = 405;
        if (p.id === 'hot')
          Object.assign(old.mid, {
            quiet: false,
            quietFan: 20,
            steps: 2,
          });
        return same(p, old) ? refreshed : p;
      });
      if (!same(previous, localSettings(s))) snapshotSettings('Before preview update', previous);
      for (const d of s.devices) {
        if (!s.manual && !s.run && same(d.draft, ph('cool', 22, 80, 15))) d.draft = copy(defaults.cool);
        for (const k of Object.keys(defaults))
          if (same(d.memory[k], usual[k])) d.memory[k] = copy(defaults[k]);
          else if (d.memory[k]) (d.recalled ??= {})[k] = true;
      }
    }
    // Old Demo C nights can contain a temporary ceiling. Preserve their actual
    // per-step values as individual edits so they remain visible and reversible.
    function migrateFanCeiling() {
      const convert = (p, edits) => {
        if (!p?.stages || !edits) return;
        for (const x of p.stages)
          if (x.beforeQuiet != null) {
            if (x.mode !== 'pause' && x.until > s.now && x.f !== x.base?.f)
              edits[x.key] = {
                ...edits[x.key],
                f: x.f,
              };
            else if (x.mode !== 'pause' && x.until > s.now && edits[x.key]?.f != null) edits[x.key].f = x.f;
            delete x.beforeQuiet;
          }
        p.quietCap = null;
        delete p.quietIssue;
        if (p.alarmReview) p.alarmReview.cap = null;
      };
      if (s.quietPlan) {
        if (sameNight(s.quietPlan)) convert(draftPlan(), s.edits);
        s.quietPlan = null;
      }
      if (s.draftReview) s.draftReview.cap = null;
      for (const r of [s.run, s.resume])
        if (r?.quietCap || r?.stages?.some(x => x.beforeQuiet != null)) convert(r, r.edits);
      if (s.status && /^Quiet (?:·|limit|ended)/.test(s.status.head || '')) s.status = null;
    }
    function loadLocal() {
      nightConflict = false;
      canSave = true;
      try {
        lastSaved = localStorage.getItem(STORE);
        const data = JSON.parse(lastSaved);
        if (lastSaved == null) carryOverDemo();
        if (data?.s?.version === 4 && data.s.profiles?.length && data.s.devices?.length) {
          s = {
            ...practice(),
            ...data.s,
          };
          serial = data.serial || 0;
          s.session++;
          for (let d of s.devices) {
            d.lights ??= true;
            d.beeps ??= true;
            d.known ??= true;
          }
          const v2 = !data.s.previewRevision;
          const sameTicket =
            v2 &&
            s.ticket &&
            s.ticket.key ===
              JSON.stringify([
                s.nap,
                s.device,
                s.slot,
                s.revision,
                s.nap.kind === 'alarm' ? s.alarm : null,
                s.nap.opening === 'custom' ? null : findProfile(s.nap.opening),
              ]);
          if (v2) {
            s.themeMode = s.autoTheme ? 'scheduled' : 'dark';
            s.wakeButtons = [s.notifyWake, 'extendCool', 'off'];
            s.previewRevision = 3;
          }
          fillPreviewOptions();
          if (v2) upgradeExamples();
          if (sameTicket) {
            const plan = napPlan(s.nap, s.ticket.at);
            if (!plan.error && plan.wake - s.ticket.at === s.ticket.length && plan.end === s.ticket.off)
              s.ticket.key = napKey();
          }
          migrateFanCeiling();
          if (s.manual && s.manual.session !== s.session) {
            s.manual.verified = false;
            s.manual.unlinked = true;
            journal(
              'Timer unverified',
              'This page has reopened. Set a new timer to confirm the time remaining.',
              'warn'
            );
          }
          if (s.status?.head?.startsWith('Turning off') || s.status?.head?.startsWith('After Off'))
            journal('No requests replayed', 'Session changed. Check the unit before trying again.', 'warn');
        }
        lastBackup = localStorage.getItem(SNAP);
        if (lastBackup != null)
          try {
            backupData = reopenFull(lastBackup);
          } catch {
            s.backup.error = 'The saved preview copy could not be reopened. Only a sample is available.';
          }
      } catch {
        canSave = false;
      }
    }
    function restoreDefaults() {
      s = fresh();
      backupData = partialData = null;
      try {
        localStorage.removeItem(SNAP);
        lastBackup = null;
        localStorage.removeItem(STORE);
        lastSaved = null;
      } catch {
        canSave = false;
      }
      serial = 0;
    }
    function historySample(i = 1, variant = 'initial') {
      const shift = i === 1 ? 0 : ((i * 59) % 71) - 30,
        skew = i === 1 ? 0 : ((i * 17) % 53) - 26;
      const start = 1440 * -i + 1380 + skew,
        stages = stamp(
          start,
          [30, 55, 55, 55, 55, 55, 55, 55, 45 + shift, 20, 20].map((d, n) => ({
            ...ph(n === 9 ? 'pause' : 'cool', n === 9 ? 0 : 22, [70, 65, 60, 55, 50, 45, 40, 35, 5, 0, 40][n], d),
            phase: n === 0 ? 'start' : n === 9 ? 'wake' : n === 10 ? 'after' : 'mid',
            key: 'ex' + n,
          }))
        );
      const base = snapshotPlan({
          start,
          wake: start + 480 + shift,
          end: start + 500 + shift,
          stages,
        }),
        rev = copy(base);
      rev.wake += 30;
      rev.end += 30;
      rev.stages[8].d += 30;
      rev.stages[9].at += 30;
      rev.stages[10].at += 30;
      let current = variant === 'revised' ? rev : base;
      return {
        ...current,
        key: 'sample' + i,
        name: 'Summer Cool',
        type: 'night',
        profileId: 'summer',
        elapsed: current.end - start,
        actualEnd: current.end,
        finished: true,
        asleep: i === 1 ? 403 : Math.min(458 + shift, 360 + ((i * 37) % 116)),
        events: [
          {
            at: start,
            detail: 'Programme started',
          },
          {
            at: current.end,
            detail: 'Off confirmed',
          },
        ],
        revisions: variant === 'legacy' ? [] : variant === 'revised' ? [base, rev] : [base],
      };
    }
    function sleepUnion(rows) {
      let total = 0,
        end = -1 / 0;
      for (const [a, b] of rows
        .filter(([a, b]) => Number.isFinite(a) && Number.isFinite(b) && b > a)
        .sort((a, b) => a[0] - b[0])) {
        total += Math.max(0, b - Math.max(a, end));
        end = Math.max(end, b);
      }
      return Math.round(total / 60);
    }
    function sleepExample(kind = 'night', source = 'both', overlap = true) {
      const sets = {
        short: [1, 180],
        halves: [2, 90],
        split: [6, 30],
        eight: [320, 90],
        night: [1, 24180],
      };
      let [count, len] = sets[kind],
        watch = Array.from(
          {
            length: count,
          },
          (_, i) => [len * i, len * (i + 1)]
        );
      if (kind === 'night')
        watch = [
          [0, 7200],
          [8100, 18120],
          [19020, 25980],
        ];
      let ring = watch.map(x => [...x]);
      let all = !overlap || source === 'watch' ? watch : source === 'ring' ? ring : [...watch, ...ring];
      return {
        total: sleepUnion(all),
        elapsed: all.at(-1)[1] / 60,
        count: all.length,
        original: sum(watch, ([x, y]) => Math.floor((y - x) / 60)),
      };
    }
    // Ranges use inclusive dates. Sample nights have fixed dates ending on or before day zero.
    function historyWindow(n) {
      const today = day(s.now),
        first = today - Math.min(n, s.historyDays) + 1;
      const top = s.records.filter(x => day(x.actualEnd) >= first && day(x.actualEnd) <= today);
      const start = Math.max(1, 1 - today),
        samples = Math.max(0, 2 - first - start);
      return {
        first,
        today,
        top,
        start,
        samples,
        count: top.length + samples,
      };
    }
    function historyList(n) {
      const { top, start, samples } = historyWindow(n);
      return [
        ...top,
        ...Array.from(
          {
            length: samples,
          },
          (_, i) => historySample(start + i)
        ),
      ].sort((a, b) => b.actualEnd - a.actualEnd);
    }
    function recordFor(key) {
      return (
        s.records.find(x => x.key === key) ||
        historySample(Number(String(key).replace('sample', '')) || 1, ui.historyType || 'initial')
      );
    }
    const versions = r =>
      r.revisions?.length
        ? r.revisions
        : [
            {
              start: r.start,
              end: r.end,
              wake: r.wake,
              stages: r.stages,
            },
          ];
    function csvRows(r, all = true, index = 0) {
      return versions(r).flatMap((rev, v) =>
        !all && v !== index
          ? []
          : rev.stages.map((x, i) => [
              v,
              i + 1,
              hm(x.at),
              x.mode === 'pause' ? 'Pause' : names[x.mode],
              x.mode === 'pause' ? '' : x.t,
              x.mode === 'pause' ? 0 : x.f,
              x.d,
            ])
      );
    }
    const asCsv = (r, all = true, v = 0) =>
      ['Revision,Step,Start,Mode,Target_C,Fan_percent,Minutes', ...csvRows(r, all, v).map(row => row.join(','))].join(
        '\r\n'
      );
    function download(name, data, type) {
      const blob = new Blob([data], {
          type: type + ';charset=utf-8',
        }),
        url = URL.createObjectURL(blob),
        a = document.createElement('a');
      a.href = url;
      a.download = name;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 30000);
    }
    const savedKeys = [
      'profiles',
      'weekly',
      'fallback',
      'auto',
      'nap',
      'presets',
      'alarmAccess',
      'guard',
      'theme',
      'dayTheme',
      'contrast',
      'reduce',
      'largeType',
      'fahrenheit',
      'durationWidth',
      'slot',
      'tracking',
      'health',
      'notifications',
      'notifyWake',
      'reminder',
      'historyDays',
      'remindAt',
      'remindByProfile',
      'remindLead',
      'autoTheme',
      'from',
      'to',
      'widget',
      'quick',
      'linkedQuick',
      'boost',
      'gradual',
      'cooldownSeen',
      'guardOn',
      'guardUsual',
      'wakeRules',
      'alarmRule',
      'alarmApps',
      'unnamed',
      'singleClock',
      'wakeButtons',
      'wakePresets',
      'allowLock',
      'quietStatus',
      'themeMode',
      'widgetSize',
      'widgetAction',
      'widgetButtons',
      'widgetPalette',
      'widgetWallpaper',
      'widgetSix',
      'order',
      'allowedSleepExport',
    ];
    const localSettings = obj => Object.fromEntries(savedKeys.filter(k => k in obj).map(k => [k, obj[k]]));
    function snapshotSettings(label, settings, manual = false) {
      const x = {
        id: uid(),
        t: s.now,
        label,
        manual,
        settings: copy(settings),
      };
      let n = 0;
      s.snapshots = [x, ...(s.snapshots || [])].filter(x => x.manual || ++n <= 20);
      return x;
    }
    function captureSettings() {
      const settings = localSettings(s),
        key = JSON.stringify(settings),
        prev = lastSettings.get(s),
        date = day(s.now);
      if (prev?.key !== key || prev.date !== date) {
        if (prev && prev.key !== key) snapshotSettings('Automatic', JSON.parse(prev.key));
        if (!s.snapshots?.length || (prev && prev.date !== date)) snapshotSettings('Daily', settings);
        lastSettings.set(s, {
          key,
          date,
        });
      }
    }
    function archiveSettings(settings) {
      const meta = {
        preview: 'Nocturne browser review',
        ver: 1,
        partial: true,
        settings: copy(settings),
        n: 0,
        partCount: 0,
      };
      return {
        meta,
        parts: [],
        check: digest(meta),
      };
    }
    function digest(x) {
      let n = 2166136261;
      for (const c of JSON.stringify(x)) n = Math.imul(n ^ c.codePointAt(0), 16777619);
      return (n >>> 0).toString(16);
    }
    function makeBackup(n, partial = false, seed = false) {
      const from = seed ? fresh() : s;
      let settings = copy(localSettings(from));
      if (seed) {
        const p = settings.profiles.find(x => x.id === 'summer') || settings.profiles[0];
        if (p.start.length) p.start[0].f = 90;
        settings.theme = 'midnight';
      }
      let records = partial
          ? []
          : seed
            ? Array.from(
                {
                  length: n,
                },
                (_, i) => historySample(i + 1)
              )
            : historyList(n),
        parts = [];
      for (let i = 0; i < records.length; i += 90) {
        let part = copy(records.slice(i, i + 90));
        parts.push({
          part,
          hash: digest(part),
        });
      }
      const meta = {
        preview: 'Nocturne browser review',
        ver: 1,
        partial,
        settings,
        n: records.length,
        partCount: parts.length,
      };
      if (!partial && from.reviews.length)
        meta.checkins = copy(from.reviews.filter(x => x.key && records.some(r => r.key === x.key)));
      return {
        meta,
        check: digest(meta),
        parts,
      };
    }
    function verifyBackup(b) {
      try {
        if (
          !b?.meta ||
          b.meta.preview !== 'Nocturne browser review' ||
          b.meta.ver !== 1 ||
          b.check !== digest(b.meta) ||
          b.parts.length !== b.meta.partCount ||
          b.meta.n !== sum(b.parts, x => x.part.length)
        )
          return false;
        if (
          !b.meta.settings.profiles?.length ||
          !b.meta.settings.weekly?.length ||
          !b.meta.settings.nap ||
          (b.meta.settings.nap.tail && b.meta.settings.nap.opening !== 'custom')
        )
          return false;
        return b.parts.every(
          x =>
            x.part.length <= 90 &&
            x.hash === digest(x.part) &&
            JSON.stringify(x.part).length <= 5000000 &&
            x.part.every(r => versions(r).every(v => v.stages.length > 0 && v.stages.length <= 32))
        );
      } catch {
        return false;
      }
    }
    function reopenFull(raw) {
      const file = parseFile(raw);
      if (file.profile || file.data.meta.partial) throw Error('full');
      return file.data;
    }
    function writeCheckedCopy(store, raw) {
      let previous,
        written = false;
      try {
        const checked = reopenFull(raw);
        previous = store.getItem(SNAP);
        store.setItem(SNAP, raw);
        written = true;
        // Exact bytes were validated above. Check the stored bytes before reporting success.
        if (store.getItem(SNAP) !== raw) throw Error('changed');
        return {
          ok: true,
          data: checked,
        };
      } catch {
        if (written)
          try {
            if (previous == null) store.removeItem(SNAP);
            else store.setItem(SNAP, previous);
            if (store.getItem(SNAP) !== previous) throw Error('changed');
          } catch {
            return {
              ok: false,
              uncertain: true,
            };
          }
        return {
          ok: false,
          uncertain: false,
        };
      }
    }
    function verifyLocal(only = false) {
      if (!trial && !only && newerLocal(true)) {
        s.backup.error = 'The saved demo changed in another tab. Open the saved night before replacing its copy.';
        return false;
      }
      const b = makeBackup(ui.backupSize, only);
      const broken = Math.min(1, b.parts.length - 1);
      if (ui.damaged && !only && b.parts[broken]) b.parts[broken].part[0].name = 'Damaged sample';
      if (!verifyBackup(b)) {
        s.backup.error =
          'The ' +
          (broken === 1 ? 'second' : 'first') +
          ' part failed verification. The previous full copy is unchanged.';
        return false;
      }
      const raw = JSON.stringify(b);
      let verified;
      if (!only && !trial) {
        let result;
        try {
          result = writeCheckedCopy(localStorage, raw);
        } catch {
          result = {
            ok: false,
          };
        }
        if (!result.ok) {
          s.backup.error = result.uncertain
            ? 'This browser could not save a full copy or confirm the previous one. Save the previous copy from this tab before closing it.'
            : 'This browser could not save a full copy. The previous verified copy is unchanged.';
          return false;
        }
        lastBackup = raw;
        verified = result.data;
      } else
        try {
          const file = parseFile(raw);
          if (file.profile || file.data.meta.partial !== only) throw Error('type');
          if (only) {
            partialData = file.data;
            s.backup.partial = dh(s.now);
            return true;
          }
          verified = file.data;
        } catch {
          if (!only) s.backup.error = 'The new sample copy could not be reopened. The previous full copy is unchanged.';
          return false;
        }
      backupData = verified;
      s.backup = {
        ...s.backup,
        last: dh(s.now),
        count: b.meta.n,
        error: '',
        latest: 'full',
        parts: b.parts.length,
      };
      return true;
    }
    function baseBackup() {
      if (!backupData) backupData = makeBackup(330, false, true);
      return backupData;
    }
    function matchedEdits(old, next, edits) {
      const kept = {};
      if (!old || !next || old.id !== next.id) return kept;
      for (const [key, value] of Object.entries(edits)) {
        const [, part, idx] = key.match(/^(start|wake|after|mid)(\d+)/) || [];
        if (!part) continue;
        const a = part === 'mid' ? old.mid : old[part]?.[+idx],
          b = part === 'mid' ? next.mid : next[part]?.[+idx];
        if (!a || !b || JSON.stringify(a) !== JSON.stringify(b)) continue;
        if (old.min !== next.min || old.max !== next.max || old.tmin !== next.tmin || old.tmax !== next.tmax) continue;
        if (part === 'mid' && old.repeat !== next.repeat) continue;
        kept[key] = value;
      }
      return kept;
    }
    function comparison() {
      let b =
          ui.restoreFrom === 'partial' && partialData
            ? partialData
            : ui.restoreFrom === 'file' && ui.upload
              ? ui.upload
              : baseBackup(),
        full =
          (ui.restoreKind === 'full' && !b.meta.partial) ||
          (ui.restoreKind === 'settings' && b.meta.partial && !(ui.restoreFrom === 'file' && ui.profileOnly));
      let all = b.meta.settings.profiles;
      let incoming = all.find(x => x.id === ui.importId) || all[0],
        old = findProfile(incoming.id) || s.profiles.find(x => x.name === incoming.name),
        replace = !!old && ui.strategy === 'replace';
      const config = b.meta.settings,
        weekday = dow(tod(s.now) < 720 ? s.now - 1440 : s.now);
      const target =
        config.profiles.find(x => x.id === s.profileId) ||
        config.profiles.find(x => x.id === config.weekly[weekday]) ||
        config.profiles.find(x => x.id === config.fallback);
      const next = full ? target : replace && old?.id === chosen().id ? incoming : chosen();
      const kept = matchedEdits(chosen(), next, s.edits);
      const dropped = Object.keys(s.edits).filter(key => !(key in kept));
      return {
        b,
        full,
        incoming,
        old,
        replace,
        safe: !dropped.length,
        kept,
        dropped,
        next,
      };
    }
    // Match local lock-screen consent and alarm policy. App permissions and sample CSV opt-in
    // belong to this browser and are deliberately kept out of a restore operation.
    function restoredPreferences(settings, current = s) {
      const next = copy(localSettings(settings));
      next.linkedQuick ??= [];
      next.remindByProfile ??= false;
      next.remindLead ??= 30;
      for (const k of ['allowLock', 'allowedSleepExport', 'alarmAccess', 'health']) next[k] = current[k];
      if (next.unnamed === 'always') next.unnamed = 'ask';
      if (next.auto) {
        next.auto.enabled = false;
        next.auto.skip = null;
      }
      return next;
    }
    function applyBackup() {
      let { b, full, incoming, old, replace, kept } = comparison();
      if (!verifyBackup(b)) return 'This copy failed verification.';
      if (s.run || s.manual || queue) return 'Finish the current programme first.';
      const win = copy(s.window);
      if (full) {
        if (!lastSettings.has(s)) snapshotSettings('Before restore', localSettings(s));
        const before = s.quick;
        Object.assign(s, restoredPreferences(b.meta.settings));
        applyQuickControls(before);
        s.auto.enabled = false;
        s.ticket = null;
        s.napSkip = null;
        s.lastAuto = null;
        s.ticketNote = 'Cleared by restore · review before scheduling';
        s.autoResult = 'Disabled after restore';
        if (!b.meta.partial) {
          s.records = copy(b.parts.flatMap(x => x.part).filter(x => x.key.startsWith('r')));
          for (const device of s.devices) delete device.finishCheck;
          s.reviews = copy(b.meta.checkins || []);
          s.savedCheckins = Object.fromEntries(s.reviews.map(x => [x.key, x]));
          serial = Math.max(serial, ...s.records.map(x => Number(x.key.slice(1)) || 0));
        }
        fillPreviewOptions();
        s.quietPlan = null;
        s.draftReview = null;
        s.resume = null;
        s.recap = null;
        s.wakePrompt = null;
        s.reminded = false;
        s.startPrompt = null;
        s.lastStartNotice = null;
        s.dismissedStart = null;
        if (!findProfile(s.profileId)) s.profileId = null;
      } else if (replace) {
        let id = old.id;
        Object.assign(old, copy(incoming), {
          id,
        });
      } else
        s.profiles.push({
          ...copy(incoming),
          id: uid(),
          name: incoming.name.slice(0, 32) + (old ? ' (copy)' : ''),
          star: false,
        });
      s.window = win;
      s.edits = kept;
      journal(
        full ? 'Simulated restore complete' : 'Profile imported',
        full
          ? 'Auto-start disabled. Review your next night.'
          : replace
            ? 'The affected assignments use the replacement.'
            : 'Current weekly assignments were kept.'
      );
      return '';
    }
    // === Temporary actions, undo and wake changes ===
    // All decisions are local to the simulated BedJet.
    const wakeStart = p => p.stages.find(x => x.phase === 'wake')?.at ?? p.wake;
    const resumeExpiry = r => Math.min(r.wake, r.stoppedAt + 15);
    const eligibleResume = r =>
      r && !r.test && !r.untracked && (r.type === 'night' || (r.type === 'nap' && !r.fixedNap));
    const resumeAvailable = r =>
      eligibleResume(r) &&
      r.device === s.device &&
      s.now >= r.stoppedAt &&
      s.now < resumeExpiry(r) &&
      (r.returnSlot == null || r.returnSlot === s.slot) &&
      (r.returnVersion == null || r.returnVersion === s.revision);
    // Keep the old deadline even if an adjustment changes the manual command number.
    function carryOffer() {
      if (!s.resume) return;
      if (!resumeAvailable(s.resume)) s.resume = null;
      else s.resume.returnVersion = s.revision + 1;
    }
    function forcedGap(row) {
      return {
        ...row,
        mode: 'pause',
        t: null,
        f: 0,
        spent: true,
        restore: {
          mode: row.mode,
          t: row.t,
          f: row.f,
        },
        beforeQuiet: void 0,
      };
    }
    function preserveGaps(p, prior = p) {
      if (!prior?.spent?.length) return p;
      return {
        ...p,
        spent: prior.spent,
        stages: p.stages.map(x => (x.mode === 'turbo' && prior.spent.includes(x.key) ? forcedGap(x) : x)),
      };
    }
    function suppressStartedTurbo(p, time, inclusive = false) {
      for (const x of p.stages)
        if (x.mode === 'turbo' && x.until > time && (x.at < time || (inclusive && x.at === time)))
          p.spent = [...new Set([...(p.spent || []), x.key])];
      return preserveGaps(p);
    }
    function remainingOffer(offer = s.resume) {
      if (!resumeAvailable(offer)) return null;
      let r = suppressStartedTurbo(copy(offer), s.now, true);
      r.gap = (r.gap || 0) + s.now - r.stoppedAt;
      if (s.now > r.stoppedAt)
        (r.interruptions ??= []).push({
          at: r.stoppedAt,
          d: s.now - r.stoppedAt,
        });
      delete r.returnVersion;
      delete r.returnSlot;
      delete r.pendingWake;
      const x = active(r);
      if (!x) return null;
      return {
        r,
        x,
        until: resumeExpiry(offer),
        left: resumeExpiry(offer) - s.now,
      };
    }
    // A clock-timed Middle of at least ten minutes must still fit after returning.
    // Check capacity for the remaining programme, including the temporary prefix.
    function temporaryIssue(r, d, parts = 1) {
      if (!r || r.type !== 'night' || r.untracked) return 'A tracked night is needed for a return.';
      if (!reporting()) return 'Wait for a matching programme report.';
      if (r.temp) return 'A temporary action is already running.';
      if (!Number.isInteger(d) || d < 1 || d > 60) return 'Choose a time from 1 to 60 minutes.';
      const until = s.now + d,
        tail = r.stages.filter(x => x.until > until);
      if (until >= wakeStart(r) || !tail.some(x => x.phase === 'mid' && x.until - Math.max(x.at, until) >= 10))
        return 'Keep ten minutes of Middle before Wake-up at ' + hm(wakeStart(r)) + '.';
      if (tail.length + parts > 32) return 'The return would need more than 32 steps.';
      return '';
    }
    function temporaryOptions(r, x, request = 10) {
      const max = Math.min(60, maxTime(x.mode, x.t, x.f)),
        ok = [];
      for (let d = 1; d <= max; d++) if (!temporaryIssue(r, d)) ok.push(d);
      const low = ok[0] ?? 0,
        high = ok.at(-1) ?? 0,
        d = clamp(request, low, high);
      const dest = active(r, s.now + d);
      return {
        low,
        high,
        d,
        why: high ? '' : temporaryIssue(r, Math.min(max, Math.max(1, request))),
        next: dest?.mode === 'turbo' && dest.at < s.now + d ? forcedGap(dest) : dest,
      };
    }
    function enterTemporary(r, steps, grant = null) {
      if (!r || r !== s.run || !steps?.length) return 'Review this night again.';
      let cursor = s.now;
      for (const x of steps) {
        const cap = quietNow(r);
        if (x.at !== cursor || x.d !== x.until - x.at || x.d < 1 || !temps[x.mode] || x.d > maxTime(x.mode, x.t, x.f))
          return 'Review the temporary action.';
        if (cap && x.f > cap) return 'This action exceeds the quiet limit.';
        if (x.f < r.profile.min || x.f > r.profile.max || x.t < r.profile.tmin || x.t > r.profile.tmax)
          return 'Check the profile limits.';
        cursor = x.until;
      }
      const issue = temporaryIssue(r, cursor - s.now, steps.length);
      if (issue) return issue;
      if (firstSilentConflict(r, s.now, cursor) && grant !== grantKey(r, steps))
        return 'Review the 0% interval before sending.';
      const multi = steps.length > 1,
        first = steps[0],
        label = multi ? 'Boost' : names[first.mode];
      r.temp = {
        ...first,
        until: cursor,
        ...(multi
          ? {
              sequence: copy(steps),
            }
          : {}),
      };
      r.events.push({
        at: s.now,
        detail: label + ' until ' + hm(cursor),
      });
      clearStageUndo();
      s.revision++;
      log('Temporary ' + level(first) + ' · resume ' + hm(cursor));
      return '';
    }
    function returnReading(r = s.run, kind = 'ok') {
      if (!r || r !== s.run || !online() || !active(r) || kind === 'none') return null;
      const x = active(r);
      return {
        device: s.device,
        session: s.session,
        owner: r.id,
        revision: s.revision,
        step: x.key,
        minute: s.now,
        start: r.start,
        end: r.end,
        offset: s.offset,
        mode: x.mode,
        temperature: x.t,
        fan: x.f,
        until: x.until,
        ...(kind === 'stale'
          ? {
              minute: s.now - 1,
            }
          : kind === 'unit'
            ? {
                device: -1,
              }
            : kind === 'step'
              ? {
                  step: 'old',
                }
              : kind === 'connection'
                ? {
                    session: s.session - 1,
                  }
                : kind === 'different'
                  ? {
                      owner: 'another',
                    }
                  : {}),
      };
    }
    function acceptReturn(r, reading) {
      const x = r && active(r);
      if (!reading || r !== s.run || !x || r.temp || !online() || r.untracked || r.device !== s.device) return false;
      const expected = returnReading(r);
      if (
        !expected ||
        !Number.isInteger(reading.offset) ||
        Math.abs(reading.offset) > 90 ||
        !Object.keys(expected).every(k => reading[k] === expected[k])
      )
        return false;
      delete r.waitReport;
      return true;
    }
    function finishTemporary() {
      const r = s.run;
      if (!r?.temp) return;
      r.temp = null;
      Object.assign(r, suppressStartedTurbo(r, s.now));
      r.waitReport = true;
      acceptReturn(r, returnReading(r, s.sim.returnReport || 'ok'));
      delete s.sim.returnReport;
      const detail = reporting() ? 'Programme resumed · ' + level(active(r)) : 'Return due · waiting for confirmation';
      r.events.push({
        at: s.now,
        detail,
      });
      s.revision++;
      log(detail);
    }
    // Keep one inverse change, scoped to this exact programme and connection.
    let stageUndo = null;
    function clearStageUndo() {
      stageUndo = null;
    }
    function undoIdentity(p) {
      return JSON.stringify([
        p.id || null,
        p.profile?.id,
        s.device,
        s.session,
        s.revision,
        p.start,
        p.wake,
        quietNow(p),
        active(p)?.key,
        p.edits,
        p.stages.map(x => [x.key, x.mode, x.t, x.f, x.at, x.until]),
      ]);
    }
    function rememberStageUndo(before, oldEdits, k) {
      const p = plan(),
        x = p.stages.find(y => y.key === k);
      if (!x || (!differentOutput(before, x) && JSON.stringify(oldEdits[k]) === JSON.stringify(p.edits[k]))) return;
      stageUndo = {
        owner: s,
        key: k,
        token: undoIdentity(p),
        prior: copy(oldEdits[k] || {}),
        wasEdited: Object.hasOwn(oldEdits, k),
        old: level(before),
      };
    }
    function stageUndoFor(p, k) {
      const u = stageUndo,
        x = p.stages.find(y => y.key === k);
      if (!u || u.owner !== s || u.key !== k || !x || editReason(p, x) || u.token !== undoIdentity(p)) return null;
      return u;
    }
    function undoStage(k) {
      const p = plan(),
        u = stageUndoFor(p, k);
      if (!u) return 'The step or connection changed. Review the current values.';
      const edits = copy(p.edits);
      if (u.wasEdited) edits[k] = u.prior;
      else delete edits[k];
      const next = limitNight(
        {
          ...p,
          edits,
          stages: stamp(
            p.start,
            p.stages.map(x => x.base),
            edits,
            p.profile
          ),
        },
        p.quietCap ?? null,
        p
      );
      const row = next.stages.find(x => x.key === k);
      if (next.quietIssue || row.d > maxTime(row.mode, row.t, row.f))
        return next.quietIssue || 'The previous controls no longer fit.';
      const check = shortCheck(p, next);
      if (check.error) return check.error;
      if (s.run) {
        keepShortControls(s.run, check);
        s.run.edits = edits;
        s.run.stages = next.stages;
        reviseRun();
      } else s.edits = edits;
      clearStageUndo();
      log('Undid last adjustment · ' + level(row));
      return '';
    }
    // Each clock change replaces the previous suggestion. Re-evaluate the proposed move
    // on every view and at acceptance. A held move never issues a command on reconnect.
    function heldAlarm(r = s.run) {
      const h = r?.pendingWake;
      if (
        !h ||
        r !== s.run ||
        h.run !== r.id ||
        h.device !== s.device ||
        h.t !== s.alarm ||
        h.source !== s.alarmSource ||
        h.wake !== r.wake
      )
        return null;
      const c = reviewAlarm(h.t, h.source),
        summary = changeSummary(c, h.t);
      if (!summary) return null;
      return {
        h,
        summary,
        canApply: !c.held && c.after !== c.before,
        reason: c.held ? c.message : '',
        token: JSON.stringify([h, s.session, s.revision, s.now, summary.signature]),
      };
    }
    function applyHeldAlarm(token) {
      const next = heldAlarm();
      if (!next || token !== next.token || !next.canApply) return 'Conditions changed. Review the latest wake first.';
      moveAlarm(next.h.t, next.h.source);
      return '';
    }
    // A near miss is never corrected automatically. Test each proposed wake using
    // the actual edited night, including the quiet ceiling and missing-step checks.
    function nearestWakes(p, at, wake, edits, cap) {
      const out = [];
      for (const sign of [-1, 1])
        for (let q = 1; q <= 30; q++) {
          const t = wake + sign * q;
          if (t - at < 60 || t - at > 1080) continue;
          const n = prepareNight(p, at, t, edits, cap);
          if (!n.error) {
            out.push(n);
            break;
          }
        }
      return out;
    }
    function uninterrupted(steps) {
      let prior = null,
        minutes = 0,
        first = 0;
      for (const [i, x] of steps.entries()) {
        if (prior && !differentOutput(prior, x)) minutes += x.d;
        else {
          first = i;
          minutes = x.d;
        }
        prior = x;
        const limit = maxTime(x.mode, x.t, x.f);
        if (['heat', 'turbo'].includes(x.mode) && minutes > limit)
          return {
            first,
            i,
            minutes,
            limit,
            over: minutes - limit,
            mode: x.mode,
            message:
              (first === i ? 'Step ' + (i + 1) : 'Steps ' + (first + 1) + '–' + (i + 1)) +
              ' run ' +
              names[x.mode] +
              ' continuously for ' +
              duration(minutes) +
              '. The limit at these settings is ' +
              duration(limit) +
              '.',
          };
      }
      return null;
    }
    // Start-day and wake-day labels are kept separately. Previewing a week assumes
    // the same sample alarm on each selected day. No real alarms are scheduled.
    function autoWindow(a = s.auto, from = s.now + 1, until = from + 10080) {
      let base = from,
        items = [];
      for (let i = 0; i < 12; i++) {
        const n = autoPlan(a, base);
        if (n.error || n.at >= until || n.at < base) break;
        items.push(n);
        base = n.at + 1;
      }
      return items;
    }
    function napConflict(at, p, a = s.auto) {
      if (!a?.enabled || p?.error || !p?.end || a.device !== s.device) return null;
      const items = autoWindow(a, s.now, p.end);
      const [first, ...others] = items.filter(
        n => n.p.end > at && a.skip !== n.key && !n.p.error && n.key !== s.lastAuto
      );
      return first
        ? {
            ...first,
            others,
          }
        : null;
    }
    function collisionToken(at, p, c) {
      return JSON.stringify([at, napKey(at), p.end, clashKeys(c), s.session]);
    }
    function skipsForNap(a, n) {
      const saved = s.napSkip;
      return !!saved && a.device === saved.device && clashItems(saved).some(x => x.at === n.at && x.key === n.key);
    }
    function releaseNapSkip() {
      if (s.ticket && s.napSkip?.ticketAt === s.ticket.at) s.napSkip = null;
    }
    function describeTicket(t = s.ticket) {
      if (!t) return [];
      const nap = scheduledSettings(t),
        after = napPlan(nap, t.at),
        diff = [];
      const change = (label, before, now) => {
        if (before !== now)
          diff.push({
            label,
            before,
            now,
          });
      };
      change('BedJet', s.devices[t.device]?.name || 'Unavailable', device().name);
      change('Slot', String(t.slot), String(s.slot));
      if (nap.kind === 'alarm') {
        change('Alarm', t.alarm == null ? 'Off' : hm(t.alarm), s.alarm == null ? 'Off' : hm(s.alarm));
        change('Source', t.clock || 'Unknown', s.alarmSource);
      }
      change('Wake', dh(t.at + t.length), after.error ? 'Review' : dh(after.wake));
      change('Off', dh(t.off), after.error ? 'Review' : dh(after.end));
      if (t.preview?.stages)
        for (let i = 0; i < Math.max(t.preview.stages.length, after.stages.length); i++) {
          const show = x => (x ? level(x) + ' · ' + duration(x.d) : '—');
          change('Step ' + (i + 1), show(t.preview.stages[i]), show(after.stages[i]));
        }
      if (!diff.length && needsReview())
        diff.push({
          label: 'Checks',
          before: 'Previously reviewed',
          now: ticketIssue(),
        });
      return diff;
    }
    function suggestedSequenceFix(src) {
      const conflict = uninterrupted(src);
      if (!conflict) return null;
      const out = copy(src);
      let remove = conflict.over;
      for (let i = conflict.i; i >= conflict.first && remove > 0; i--) {
        const cut = Math.min(out[i].d, remove);
        out[i].d -= cut;
        remove -= cut;
      }
      const trimmed = out.filter(x => x.d);
      return trimmed.length && !uninterrupted(trimmed) ? trimmed : null;
    }
    function suggestedNapFix(n) {
      if (n.kind !== 'duration' || n.opening !== 'custom') return null;
      const p = napPlan(n),
        c = p.conflict;
      if (!c) return null;
      const steps = suggestedSequenceFix(n.steps);
      const fix = copy(n);
      if (steps) fix.steps = steps;
      else if (n.fill) fix.cap = n.cap - c.over;
      else return null;
      if (fix.cap <= 0 || napPlan(fix).error) return null;
      return fix;
    }
    // Separate elapsed minutes from time-of-day labels in the UK clock-change example.
    // The three dates are fixtures, never taken from the phone or used to set real alarms.
    const clockCases = {
      march: {
        date: '27–28 March 2027',
        title: 'Clocks forward',
        boundary: 90,
        delta: 60,
        before: 'GMT',
        after: 'BST',
      },
      ordinary: {
        date: '20–21 February 2027',
        title: 'Ordinary night',
        boundary: 1 / 0,
        delta: 0,
        before: 'GMT',
        after: 'GMT',
      },
      october: {
        date: '30–31 October 2027',
        title: 'Clocks back',
        boundary: 150,
        delta: -60,
        before: 'BST',
        after: 'GMT',
      },
    };
    function localClock(d, elapsed) {
      const after = elapsed >= d.boundary,
        t = 1410 + elapsed + (after ? d.delta : 0);
      const zone = after ? d.after : d.before;
      return {
        minute: hm(t),
        zone,
        stamp: hm(t) + ' ' + zone,
        offset: zone === 'BST' ? 60 : 0,
      };
    }
    // Match the Android continuation, using the underlying controls. Apply edits and Quiet only
    // once the new timetable has stable stage identities. A spent Turbo has its own time budget.
    function reflowMiddle(r, wake) {
      const p = r.profile,
        m = p.mid,
        x = active(r);
      if (m.mode === 'turbo') return retimeTurbo(r, wake);
      const fresh = compile(p, r.start, wake, r.edits);
      if (x?.phase !== 'mid' || fresh.error) return fresh;
      const middle = r.stages.filter(y => y.phase === 'mid'),
        remaining = middle.filter(y => y.until > s.now);
      const fail = error => ({
        ...fresh,
        error,
      });
      const before = r.stages.slice(0, x.index).map(y => y.base);
      const carried = {
          ...m,
        },
        prior = x.base;
      const runStart = (y, i) =>
        i === 0 || remaining[i - 1].base.t !== y.base.t || (!m.quiet && remaining[i - 1].base.f !== y.base.f);
      carried.steps = clamp(remaining.filter(runStart).length, 1, 8);
      if (m.t !== m.tTo) carried.t = prior.t;
      if (!m.quiet && m.f !== m.to) carried.f = prior.f === round5(m.to) ? m.to : prior.f;
      if (m.quiet) {
        const end = middle.find(y => y.base.f !== round5(m.f))?.at ?? middle.at(-1).until;
        carried.settle = round5(m.f) === round5(m.quietFan) ? 0 : Math.max(0, end - s.now);
      }
      const planned = compile(
        {
          ...p,
          start: [],
          mid: carried,
        },
        s.now,
        wake,
        {},
        true
      );
      if (planned.error) return fail(planned.error);
      const rows = planned.stages.filter(y => y.phase === 'mid').map(y => y.base);
      const issue = 'This alarm move would change the active step. Review the remaining programme first.';
      if (!rows.length) return fail('There is no time for Middle before the new wake-up.');
      const sameStart = !differentReading(prior, rows[0]);
      if (!sameStart && (Object.keys(r.edits || {}).length || r.quietCap)) return fail(issue);
      if (!sameStart && s.now > x.at)
        before.push({
          ...prior,
          d: s.now - x.at,
        });
      const reserved = new Set(before.map(y => y.key)),
        next = [];
      // On a constant-temperature Quiet programme, native continuation may collapse several
      // identical steps. Preserve an explicit 0% slot by retaining its own sub-interval.
      for (const [i, row] of rows.entries()) {
        const matches = remaining.filter(y => !reserved.has(y.key) && !differentReading(y.base, row));
        const repeated =
          matches.length > 1 &&
          matches.some(y => r.edits[y.key]) &&
          !rows.slice(i + 1).some(y => !differentReading(y, row));
        if (repeated && row.d < matches.length) return fail('A saved adjustment would lose its time slot.');
        const parts = repeated
          ? matches
          : [
              i === 0 && sameStart
                ? x
                : matches[0] ||
                  (rows.length === remaining.length && !reserved.has(remaining[i].key) ? remaining[i] : null),
            ];
        const lens = shares(row.d, parts.length);
        for (const [j, part] of parts.entries()) {
          const key = part?.key || 'shift-' + s.now + '-' + i;
          if (reserved.has(key)) return fail('A step identity changed. Review the remaining plan.');
          reserved.add(key);
          next.push({
            ...row,
            key,
            d: lens[j] + (!i && !j && sameStart ? s.now - x.at : 0),
          });
        }
      }
      const tail = planned.stages.filter(y => y.phase !== 'mid').map(y => y.base);
      const stages = stamp(r.start, [...before, ...next, ...tail], r.edits, p);
      if (
        stages.length > 32 ||
        stages.at(-1)?.until !== fresh.end ||
        stages.some(y => y.d > maxTime(y.mode, y.t, y.f) || y.d > maxTime(y.base.mode, y.base.t, y.base.f))
      )
        return fail('Check the remaining time and stage limits.');
      return {
        ...fresh,
        stages,
        reflow: true,
      };
    }
    // A time change must never add another Turbo allowance after a Turbo has started.
    function retimeTurbo(r, wake) {
      const fresh = compile(r.profile, r.start, wake, r.edits),
        x = active(r);
      if (fresh.error || x?.phase !== 'mid' || s.now === r.stages.find(y => y.phase === 'mid')?.at) return fresh;
      const stop = why => ({
        ...fresh,
        error: why,
      });
      const remaining = r.stages.filter(y => y.phase === 'mid' && y.until > s.now);
      const before = r.stages.slice(0, x.index).map(y => y.base);
      const tail = fresh.stages.filter(y => y.phase === 'wake' || y.phase === 'after').map(y => y.base);
      let left = wakeStart(fresh) - s.now;
      const problem = 'The remaining stages no longer fit. Choose a later wake.';
      if (left < remaining.length) return stop(problem);
      const durations = remaining.map(y => y.until - Math.max(y.at, s.now));
      const funds = [];
      for (const [i, y] of remaining.entries())
        if (y.base.mode === 'turbo') left -= durations[i];
        else funds.push(i);
      if (left < funds.length || (!funds.length && left !== 0)) return stop(problem);
      const weight = sum(funds, i => durations[i]);
      let used = 0,
        planned = 0;
      for (const [pos, i] of funds.entries()) {
        used += durations[i];
        const end = clamp(Math.floor((used * left) / weight), planned + 1, left - (funds.length - pos - 1));
        durations[i] = end - planned;
        planned = end;
      }
      durations[0] += s.now - x.at;
      const middle = remaining.map((y, i) => ({
        ...y.base,
        d: durations[i],
      }));
      const stages = stamp(r.start, [...before, ...middle, ...tail], r.edits, r.profile);
      if (
        stages.length > 32 ||
        stages.at(-1)?.until !== fresh.end ||
        stages.some(y => y.d > maxTime(y.mode, y.t, y.f) || y.d > maxTime(y.base.mode, y.base.t, y.base.f))
      )
        return stop(problem);
      return {
        ...fresh,
        stages,
        reflow: true,
      };
    }
    function firstSilentConflict(p, from, until) {
      const hits = p.stages.filter(x => x.mode === 'pause' && x.at < until && from < x.until);
      if (!hits.length) return null;
      const start = Math.max(from, hits[0].at);
      return {
        start,
        length: sum(hits, x => Math.min(until, x.until) - Math.max(from, x.at)),
        before: start - from,
        first: hits[0],
      };
    }
    function outputBoundaries(p, from) {
      const stages = forecastStages(p);
      return [
        from,
        ...stages.filter((x, i) => x.at > from && (!i || differentOutput(x, stages[i - 1]))).map(x => x.at),
        p.end,
      ];
    }
    function liveKey() {
      const x = s.manual;
      return JSON.stringify([
        s.device,
        s.session,
        s.revision,
        s.now,
        x?.verified,
        x?.mode,
        x?.t,
        x?.f,
        x?.end,
        changingFan?.target,
      ]);
    }
    function draftFromLive(token) {
      const x = s.manual;
      if (!x || !online() || !x.verified || x.mode !== 'cool' || token !== liveKey() || x.end <= s.now || changingFan)
        return 'The Cool reading changed. Check it again.';
      device().draft = ph(x.mode, x.t, x.f, x.end - s.now);
      return '';
    }
    function grantKey(r, steps) {
      return JSON.stringify([
        s.now,
        s.session,
        s.device,
        s.revision,
        reporting(),
        r.id,
        r.untracked,
        reviewSignature(r),
        steps,
      ]);
    }
    function evidenceSpan(r) {
      if (!Array.isArray(r?.playback)) return null;
      const start = r.start,
        end = Math.max(start, r.actualEnd),
        out = {
          span: end - start,
          active: 0,
          silent: 0,
          gaps: 0,
          interrupted: 0,
          firstInterruption: null,
          firstGap: null,
          firstSilent: null,
          breaks: [],
        };
      let at = start;
      const gap = stop => {
        if (stop <= at) return;
        out.gaps += stop - at;
        out.firstGap ??= at;
        out.breaks.push({
          at,
          d: stop - at,
          kind: 'gap',
        });
        at = stop;
      };
      const rows = r.interruptions?.length
        ? [
            ...r.playback,
            ...r.interruptions.map(x => ({
              at: x.at,
              d: x.d,
              interrupted: true,
            })),
          ].sort((a, b) => a.at - b.at)
        : r.playback;
      for (const x of rows) {
        if (at >= end) break;
        gap(Math.min(end, x.at));
        const stop = Math.min(end, x.at + x.d);
        if (stop <= at) continue;
        const part = x.interrupted ? 'interrupted' : x.mode === 'pause' ? 'silent' : 'active';
        if (part === 'interrupted') out.firstInterruption ??= at;
        if (part === 'silent') out.firstSilent ??= at;
        out[part] += stop - at;
        out.breaks.push({
          at,
          d: stop - at,
          kind: part,
        });
        at = stop;
      }
      gap(end);
      return out;
    }
    function watchEnd(r, record) {
      if (!s.tracking || r.test || r.untracked) return;
      if (!record || record.actualEnd !== s.now) return;
      if (!reporting()) {
        record.endState = 'unknown';
        record.lastSeen = s.seenAt ?? null;
        record.device = r.device;
        device().finishCheck = {
          key: record.key,
          at: s.now,
        };
      } else record.endState = 'confirmed';
    }
    function noteStandby() {
      const d = device(),
        pending = d.finishCheck;
      if (!pending || !reporting() || s.run || s.manual || queue) return false;
      const rec = s.records.find(r => r.key === pending.key && r.device === s.device && r.actualEnd === pending.at);
      delete d.finishCheck;
      if (!rec || rec.endState !== 'unknown') return false;
      rec.observedStandby = s.now;
      rec.events.push({
        at: s.now,
        detail: 'Standby observed after reconnect · planned finish remains unconfirmed',
      });
      return true;
    }
    // A profile id refers to independent choices. Never redirect those choices to
    // the next item in the list. References to other ids are left alone.
    function removeProfileLinks(id, auto, tonight) {
      return {
        auto:
          auto.profile === id
            ? {
                ...auto,
                enabled: false,
                profile: null,
              }
            : auto,
        tonight: tonight === id ? null : tonight,
      };
    }
    function profileBlock(id) {
      if (!findProfile(id) || s.profiles.length <= 1) return 'Keep at least one profile.';
      if (s.run?.profile?.id === id) return 'This profile is running. Finish the programme first.';
      if (s.fallback === id) return 'Choose another default before removing this profile.';
      if (s.weekly.includes(id)) return 'Reassign ' + assigned(id).join(', ') + ' in Weekly schedule first.';
      if (s.nap.opening === id || s.ticket?.custom?.opening === id || s.ticket?.reviewedOpening === id)
        return 'Choose a different nap opening and review any scheduled nap first.';
      if (s.resume?.profile?.id === id || s.resume?.r?.profile?.id === id)
        return 'Finish or dismiss the resumable night first.';
      return '';
    }
    const removalToken = id =>
      JSON.stringify([
        findProfile(id),
        s.weekly,
        s.fallback,
        s.auto,
        s.profileId,
        s.nap.opening,
        s.ticket?.at,
        s.ticket?.custom?.opening,
        s.session,
        s.device,
        s.revision,
        s.run?.id,
        s.now,
      ]);
    function removeDemoProfile(f) {
      const { id, stamp } = f;
      if (stamp !== removalToken(id)) return 'These links have changed. Review the profile again.';
      const reason = profileBlock(id);
      if (reason) return reason;
      const links = removeProfileLinks(id, s.auto, s.profileId);
      if (s.profileId === id) {
        s.edits = {};
        s.window = null;
        s.locked = null;
        s.quietPlan = null;
        s.draftReview = null;
        s.wakeOverride = null;
        s.wakeChoice = null;
        s.profileId = links.tonight;
      }
      if (s.auto.profile === id) {
        s.auto = {
          ...links.auto,
          skip: null,
          remind: false,
        };
        s.lastAuto = null;
        s.startPrompt = null;
        s.dismissedStart = null;
        s.lastStartNotice = null;
        s.autoResult = 'Profile removed · choose a new schedule';
        s.napSkip = null;
      }
      s.profiles = s.profiles.filter(p => p.id !== id);
      return '';
    }
    // === Manual limits, history export and time changes ===
    // Saved sequences and live Remote controls intentionally use different native limits.
    function quickStepIssue(x) {
      if (!x || !Object.hasOwn(temps, x.mode)) return 'Choose a running mode or no airflow.';
      if (x.mode === 'turbo' && (x.f !== 100 || x.d !== 10 || x.t !== 43))
        return 'Sequence Turbo uses 10 minutes at 43°C and 100%.';
      if (x.mode === 'pause') {
        if (x.f !== 0 || ![null, 0].includes(x.t)) return 'No airflow has no target and uses 0% fan.';
      } else {
        const [lo, hi] = temps[x.mode];
        if (!Number.isInteger(x.t) || x.t < lo || x.t > hi) return 'Choose a whole degree in the temperature range.';
      }
      if (!Number.isInteger(x.f) || x.f < 0 || x.f > 100 || x.f % 5) return 'Choose a fan speed in 5% steps.';
      if (!Number.isInteger(x.d) || x.d < 1 || x.d > maxTime(x.f ? x.mode : 'pause', x.t, x.f))
        return 'Review the duration of this step.';
      return '';
    }
    function sequenceIssue(xs) {
      const i = xs.findIndex(x => quickStepIssue(x));
      return i < 0 ? '' : 'Step ' + (i + 1) + ' · ' + quickStepIssue(xs[i]);
    }
    function reportedRange(m) {
      const bounds = temps[m.mode];
      if (!bounds || m.mode === 'turbo' || m.mode === 'pause') return null;
      if (!Object.hasOwn(m, 'temperatureBounds')) return bounds;
      const pair = m.temperatureBounds;
      if (!Array.isArray(pair) || pair.length !== 2 || !pair.every(t => Number.isSafeInteger(t * 2))) return null;
      const lo = Math.max(bounds[0], pair[0]),
        hi = Math.min(bounds[1], pair[1]);
      return lo > hi ? null : [lo, hi];
    }
    function nearestControl(m, key, target, minutes) {
      if (!m || !['t', 'f'].includes(key) || !Number.isFinite(target) || !Number.isSafeInteger(minutes) || minutes <= 0)
        return null;
      const range = key === 'f' ? [5, 100] : reportedRange(m);
      if (!range) return null;
      const [lo, hi] = range,
        delta = key === 'f' ? 5 : 0.5;
      const fits = v => minutes <= maxTime(m.mode, key === 't' ? v : m.t, key === 'f' ? v : m.f);
      if (target < lo || target > hi || (target - lo) % delta !== 0) return null;
      if (fits(target)) return target;
      // Never recommend moving a control farther than the person's requested position.
      const sign = target < m[key] ? 1 : -1;
      for (let v = target + sign * delta; (v - m[key]) * sign <= 0; v += sign * delta) if (fits(v)) return v;
      return null;
    }
    function liveAdjustment(m, key, target) {
      const minutes = m.end - s.now,
        alt = nearestControl(m, key, target, minutes);
      const limit = maxTime(m.mode, key === 't' ? target : m.t, key === 'f' ? target : m.f);
      return {
        key,
        target,
        minutes,
        limit,
        alt: alt != null && alt !== m[key] ? alt : null,
        valid: target === alt,
      };
    }
    // These details use synthetic timings only. They never call a tracker or read a personal record.
    function qualifyingWake(item, seconds = 600) {
      if (
        !item ||
        !item.prior ||
        !item.next ||
        item.next.mode === 'pause' ||
        !differentReading(item.prior, item.next) ||
        !item.confirmed
      )
        return null;
      const windows = [...item.intervals].sort((a, b) => a.from - b.from);
      const asleep = windows.filter(x => x.kind === 'asleep' && x.until > x.from);
      if (asleep.length < 2) return null;
      const wakes = [];
      for (const x of windows.filter(x => ['awake', 'out'].includes(x.kind) && x.until > x.from)) {
        const prev = wakes.at(-1);
        if (prev && x.from <= prev.until) prev.until = Math.max(prev.until, x.until);
        else
          wakes.push({
            ...x,
          });
      }
      return (
        wakes.find(
          x =>
            x.from >= item.at &&
            x.from - item.at <= seconds &&
            asleep.some(a => a.until <= x.from) &&
            asleep.some(a => a.from >= x.until)
        )?.from ?? null
      );
    }
    function differentReading(a, b) {
      return a.mode !== b.mode || a.f !== b.f || (a.mode !== 'pause' && a.t !== b.t);
    }
    function usualBedtime(times) {
      const sorted = times
        .filter(v => Number.isInteger(v) && v >= 0 && v < 1440)
        .map(v => (v < 720 ? v + 1440 : v))
        .sort((a, b) => a - b);
      if (!sorted.length) return null;
      const i = Math.floor(sorted.length / 2);
      return {
        current: tod(sorted[i]),
        centre: tod(Math.round((sorted[i] + sorted[Math.floor((sorted.length - 1) / 2)]) / 2)),
      };
    }
    // Test on a disposable copy. Freeze the forecast before running the normal demo clock.
    // The comparison uses live simulator readings at each minute and the completed playback log.
    function compareRestOfRun(expected) {
      if (
        !trial?.review ||
        !s.run ||
        !expected ||
        s.run.id !== expected.id ||
        expected.type !== 'night' ||
        !reporting() ||
        s.run.untracked ||
        s.manual ||
        queue ||
        reviewSignature(expected) !== reviewSignature(s.run) ||
        JSON.stringify(expected.temp) !== JSON.stringify(s.run.temp) ||
        s.now < expected.start ||
        s.now >= expected.end ||
        expected.end - s.now > 2880
      )
        return {
          error: 'Review the latest programme before running the check.',
        };
      const from = s.now,
        to = expected.end,
        wake = expected.wake;
      const show = s.tracking,
        all = [],
        groups = [];
      for (let at = from; at < to; at++) {
        const predicted = rehearsalPoint(expected, at).x,
          value = actual();
        const cap = at < wake ? (expected.quietCap ?? null) : null;
        const match = !!(
          reporting() &&
          s.run &&
          s.run.wake === wake &&
          s.run.end === to &&
          quietNow(s.run) === cap &&
          s.now === at &&
          predicted &&
          value &&
          !differentOutput(predicted, value)
        );
        all.push({
          at,
          match,
          expected: level(predicted),
          simulation: level(value),
          cap,
        });
        stepClock(1);
      }
      const record =
        show && s.records[0]?.actualEnd === to && s.records[0].start === expected.start ? s.records[0] : null;
      let evidence = 0,
        matched = 0;
      for (const item of all) {
        const row = record?.playback?.find(x => x.at <= item.at && x.at + x.d > item.at);
        const x = rehearsalPoint(expected, item.at).x;
        if (row && x && !differentOutput(x, row)) evidence++;
        if (item.match) matched++;
        const history = show ? (row ? level(row) : 'No reading') : 'Not recorded';
        const prev = groups.at(-1);
        if (
          prev &&
          prev.expected === item.expected &&
          prev.simulation === item.simulation &&
          prev.cap === item.cap &&
          prev.history === history &&
          prev.match === item.match
        )
          prev.until++;
        else
          groups.push({
            ...item,
            until: item.at + 1,
            history,
          });
      }
      const off = s.now === to && online() && reporting() && !s.run && !s.manual;
      return {
        from,
        to,
        wake,
        off,
        count: all.length,
        matched,
        evidence: show ? evidence : null,
        record: record?.key,
        groups,
        complete:
          off && matched === all.length && (!show || (evidence === all.length && record?.endState === 'confirmed')),
      };
    }
    // Use wake dates for inclusion. Display the original start date alongside the schedule.
    const completedNight = r => r.type === 'night' && r.finished && r.endState !== 'unknown';
    function representativeNights(rows, limit = 1 / 0) {
      const byDate = new Map();
      for (const x of rows) {
        const date = day(x.actualEnd),
          prev = byDate.get(date);
        if (!prev || prev.elapsed < x.elapsed) byDate.set(date, x);
      }
      return [...byDate.values()].sort((a, b) => b.actualEnd - a.actualEnd).slice(0, limit);
    }
    function earlierNights(rows, current) {
      const eligible = rows.filter(
        x => x.key !== current.key && completedNight(x) && x.asleep > 0 && day(x.actualEnd) < day(current.actualEnd)
      );
      return representativeNights(eligible, 7);
    }
    function recapReadings(rows, today, includeAll = false, span = 7) {
      const entries = rows.filter(x => {
        const d = day(x.actualEnd);
        return d <= today && today - d < span;
      });
      const certain = entries.filter(x => x.endState !== 'unknown');
      const included = includeAll ? certain : representativeNights(certain.filter(completedNight));
      const average = included.length ? Math.round(sum(included, x => x.elapsed) / included.length) : null;
      return {
        entries,
        included,
        average,
        omitted: entries.length - included.length,
        missing: entries.length - certain.length,
      };
    }
    function recordMinutes(r) {
      return (
        duration(r.elapsed) +
        (r.endState === 'unknown'
          ? ' planned · Off unconfirmed'
          : r.type === 'night' && r.finished
            ? ' programme'
            : r.type === 'nap'
              ? ' nap'
              : r.type === 'preset'
                ? ' preset'
                : ' before stop')
      );
    }
    function visibleWakeButtons(locked) {
      return s.wakeButtons.slice(0, 3).filter(k => !locked || (k === 'off' && s.allowLock));
    }
    function defaultControls() {
      const x = practice();
      for (const d of s.devices) {
        if (JSON.stringify(d.draft) === JSON.stringify(s.quick.cool)) d.draft = copy(defaults.cool);
        d.memory = copy(defaults);
        delete d.recalled;
        delete d.fields;
      }
      for (const key of ['allowLock', 'gradual', 'wakeButtons', 'wakePresets', 'boost', 'quick']) s[key] = x[key];
      delete s.linkedQuick;
    }
    function recordTimes(r) {
      return hm(r.start) + '–' + hm(r.actualEnd) + (r.endState === 'unknown' ? ' planned' : '');
    }
    function csvCell(v) {
      let label = String(v ?? '');
      if (/^\s*[=+\-@]/.test(label)) label = "'" + label;
      return '"' + label.replaceAll('"', '""') + '"';
    }
    const exportDate = t => new Date(Date.UTC(2026, 11, 17 + day(t))).toISOString().slice(0, 10);
    function csvResult(r) {
      const span = evidenceSpan(r),
        known = r.endState !== 'unknown';
      return [
        hm(r.start),
        known ? hm(r.actualEnd) : '',
        known ? r.elapsed : '',
        hm(r.end),
        !known ? 'unconfirmed' : r.finished ? 'finished' : 'stopped',
        r.observedStandby == null ? '' : hm(r.observedStandby),
        span?.active ?? '',
        span?.silent ?? '',
        span?.gaps ?? '',
        span?.interrupted ?? '',
        known ? exportDate(r.actualEnd) : '',
        exportDate(r.end),
        r.end - r.start,
        r.observedStandby == null ? '' : exportDate(r.observedStandby),
      ];
    }
    function historyCsv(rows, include = s.health && s.allowedSleepExport) {
      const header =
        'Start_date,Programme,Start,Observed_end,Programme_minutes,Planned_end,End_status,Standby_observed,Reported_airflow_min,Reported_silence_min,Missing_min,Interrupted_min,Observed_end_date,Planned_end_date,Planned_span_min,Standby_date';
      const data = rows.map(x =>
        [exportDate(x.start), csvCell(x.name), ...csvResult(x), ...(include ? [x.asleep ?? ''] : [])].join(',')
      );
      return [header + (include ? ',Sample_sleep_min' : ''), ...data].join('\r\n');
    }
    // This preserves the phone alarm and affects only the active BedJet programme.
    function priorWake() {
      const r = s.run,
        previous = r?.alarmReview;
      if (
        !r ||
        r.type !== 'night' ||
        r.locked ||
        !r.follow ||
        r.device !== s.device ||
        r.pendingWake ||
        !previous ||
        previous.held ||
        previous.wake !== r.wake ||
        previous.from === r.wake ||
        r.temp ||
        r.untracked ||
        !reporting() ||
        s.manual ||
        queue
      )
        return null;
      const change = reviewAlarm(tod(previous.from), s.alarmSource);
      if (
        !change.after ||
        change.held ||
        change.after === r ||
        change.after.wake !== previous.from ||
        change.after.error
      )
        return null;
      const token = JSON.stringify([
        s.session,
        s.revision,
        s.device,
        s.slot,
        s.now,
        r.id,
        s.alarm,
        s.alarmSource,
        previous.from,
        reviewSignature(r),
        reviewSignature(change.after),
      ]);
      return {
        to: previous.from,
        off: change.after.end,
        change,
        token,
      };
    }
    function retainWake(token) {
      const action = priorWake();
      if (!action || action.token !== token) return 'The night changed. Check the wake and Off times again.';
      const { to, change } = action,
        r = s.run;
      const next = {
        ...change.after,
        locked: true,
        source: 'Tonight only',
        follow: false,
        pendingWake: null,
      };
      const message = 'Wake fixed at ' + hm(to) + ' for this night';
      const review = changeSummary(
        {
          ...change,
          after: next,
          message,
        },
        s.alarm
      );
      Object.assign(r, next, {
        alarmReview: review,
      });
      reviseRun();
      clearStageUndo();
      r.events.push({
        at: s.now,
        detail: message,
      });
      log(message + ' · phone alarm unchanged');
      return '';
    }
    function projectedStarts(a) {
      let occupiedUntil = Math.max(s.now, s.run?.end || 0, s.manual?.end || 0);
      return autoWindow(a).map(n => {
        const conflict = !n.reason && n.at < occupiedUntil;
        const result = conflict
          ? {
              ...n,
              occupiedUntil,
            }
          : n;
        if (!conflict && !n.reason) occupiedUntil = n.p.end;
        return result;
      });
    }
    const clashItems = c => (c ? [c, ...(c.others || [])] : []);
    const clashKeys = c => clashItems(c).map(n => [n.key, n.at, n.wake, n.p.end, n.p.profile?.id]);
    const napGrant = c => (c?.others?.length ? JSON.stringify(clashKeys(c)) : c?.key);
    const allNapSkips = (a, c) => !!c && clashItems(c).every(n => skipsForNap(a, n));
    function saveNapSkips(c, at) {
      const items = clashItems(c).map(n => ({
        key: n.key,
        at: n.at,
      }));
      if (!items.length) return;
      s.napSkip = {
        ...items[0],
        others: items.slice(1),
        last: items.at(-1).at,
        device: s.device,
        ticketAt: at,
      };
    }
    // A skipped start stays editable on Tonight, but should not be advertised on a widget.
    // Other conditions (charge, phone alarm, availability) are checked again at start.
    function widgetPlannedStart(a = s.auto, handled = new Set()) {
      if (!a.enabled || a.device !== s.device) return null;
      let base = s.now + 1;
      for (let i = 0; i < handled.size + clashItems(s.napSkip).length + 3; i++) {
        const n = autoPlan(a, base);
        if (n.error || n.at < base) return null;
        if (a.skip !== n.key && !skipsForNap(a, n) && s.lastAuto !== n.key && !handled.has(n.key)) return n;
        base = n.at + 1;
      }
      return null;
    }
    // Sort by instant and give a valid existing booking precedence. Late or blocked
    // entries do not consume the entire 15-minute window. This selector is read-only.
    function eligibleBooking(entries, now, ticket = null) {
      const available = entries.filter(x => !x.blocked && !x.claimed).sort((x, y) => x.at - y.at);
      const due = available.filter(x => x.at <= now && now < x.at + 900);
      const held = ticket && due.find(x => x.id === ticket.id && x.at === ticket.at);
      const next = available.find(x => x.at > now);
      return {
        choice: held || due[0] || next || null,
        keep: !!held,
        due: due.length,
      };
    }
    // Reproduce a fresh scheduling decision with two neighbouring starts. Seconds from midnight.
    // A pending alarm ticket has its own check and must never trigger a duplicate booking.
    function canCheckPlan(p) {
      return (
        !queue &&
        !changingFan &&
        !s.manual &&
        p?.type === 'night' &&
        !p.error &&
        !p.untracked &&
        !p.needsWake &&
        online() &&
        (!s.run || reporting()) &&
        s.now >= p.start &&
        s.now < p.end &&
        p.end - s.now <= 2880
      );
    }
    // A foreground-only, synchronous simulation. Work on a disposable copy including alarms,
    // reminders, history and the serial counter. No timer, export or persistence during the check.
    function verifyDetachedNight(p) {
      const stale = 'Review the latest programme before running the check.';
      if (!canCheckPlan(p) || reviewSignature(p) !== reviewSignature(plan()))
        return {
          error: stale,
        };
      const saved = {
        s,
        serial,
        trial,
        stageUndo,
        ui,
      };
      try {
        s = copy(s);
        ui = {
          page: 'tonight',
          form: {},
        };
        trial = {
          id: 'copy',
          review: true,
        };
        if (!s.run) {
          const reason = begin(copy(p));
          if (reason)
            return {
              error: reason,
            };
        }
        const checked = compareRestOfRun({
          ...copy(p),
          id: s.run.id,
        });
        return {
          ...checked,
          record: null,
          preview: true,
        };
      } finally {
        ({ s, serial, trial, stageUndo, ui } = saved);
      }
    }
    // Eligible changes require consecutive, confirmed readings and a complete sleep sample.
    function weeklyWakeTiming(records) {
      const dates = new Set(),
        groups = new Map();
      for (const record of records) {
        if (!completedNight(record) || !record.intervals?.length || !record.playback?.length) continue;
        const dayKey = day(record.actualEnd);
        dates.add(dayKey);
        for (let i = 1; i < record.playback.length; i++) {
          const prior = record.playback[i - 1],
            next = record.playback[i];
          const confirmed = prior.at + prior.d === next.at && prior.d > 0 && next.d > 0;
          const at = next.at * 60;
          const instant = qualifyingWake({
            at,
            prior,
            next,
            confirmed,
            intervals: record.intervals,
          });
          if (instant == null) continue;
          const id = JSON.stringify([prior.mode, prior.f, prior.t, next.mode, next.f, next.t]);
          if (!groups.has(id))
            groups.set(id, {
              prior,
              next,
              dates: new Set(),
            });
          groups.get(id).dates.add(dayKey);
        }
      }
      const repeated = [...groups.values()].filter(g => g.dates.size >= 2).sort((a, b) => b.dates.size - a.dates.size);
      return {
        eligible: dates.size,
        repeat: repeated[0] ?? null,
      };
    }
    // === Memory ===
    // Keep per-device changes separate from programme stages and quick defaults.
    // Only a confirmed manual adjustment can update a remembered field.
    function rememberedFields(d, k) {
      if (!d.recalled?.[k]) return [];
      return d.fields?.[k] || ['t', 'f', 'd'];
    }
    function writeMemory(d, x, keys = ['t', 'f', 'd']) {
      const k = x.mode,
        flags = [...new Set(k === 'turbo' ? keys.filter(key => key === 'f') : keys)];
      d.memory[k] = k === 'turbo' ? ph(k, 43, x.f, 10) : ph(k, x.t, x.f, x.d);
      (d.fields ??= {})[k] = flags;
      (d.recalled ??= {})[k] = !!flags.length;
    }
    function rememberControl(m, key, value) {
      if (
        !m ||
        m !== s.manual ||
        !m.verified ||
        m.once ||
        m.device !== s.device ||
        m.session !== s.session ||
        !online() ||
        queue ||
        !['t', 'f', 'd'].includes(key) ||
        m[key] !== value ||
        (key === 'd' && m.mode === 'turbo')
      )
        return false;
      const d = device(),
        k = m.mode,
        old = d.memory[k];
      writeMemory(
        d,
        {
          ...old,
          [key]: value,
        },
        [...rememberedFields(d, k), key]
      );
      return true;
    }
    function applyQuickControls(before) {
      for (const d of s.devices)
        for (const [k, x] of Object.entries(s.quick)) {
          const old = d.memory[k],
            saved = rememberedFields(d, k);
          // Earlier examples without per-field flags may carry a deliberate custom tile.
          if (!saved.length && !d.fields?.[k] && JSON.stringify(old) !== JSON.stringify(before[k])) continue;
          const combined = copy(k === 'turbo' ? defaults.turbo : x);
          for (const key of saved) combined[key] = old[key];
          d.memory[k] = combined;
          if (k === 'cool' && JSON.stringify(d.draft) === JSON.stringify(before.cool)) d.draft = copy(x);
        }
    }
    // The app can rule out a known mismatch before a mode change. A live unit may impose a lower limit.
    function recallLimits(x) {
      if (!x) return null;
      const cap = maxTime(x.mode, x.t, x.f);
      if (x.d <= cap) return null;
      const options = {
        time: {
          ...x,
          d: cap,
        },
      };
      if (x.mode === 'heat') {
        for (let t = x.t - 0.5; t >= temps.heat[0]; t -= 0.5)
          if (x.d <= maxTime('heat', t, x.f)) {
            options.temp = {
              ...x,
              t,
            };
            break;
          }
        for (let f = x.f - 5; f >= 5; f -= 5)
          if (x.d <= maxTime('heat', x.t, f)) {
            options.fan = {
              ...x,
              f,
            };
            break;
          }
      }
      return {
        cap,
        options,
      };
    }
    // Mirror QuickDefaults.resolve, including the priority of the older Extend slots.
    function quickChoice(mode, wake, overrides = {}) {
      if (overrides[mode])
        return {
          source: 'explicit',
          x: overrides[mode],
        };
      const old = wakeDefaults();
      for (const k of ['extendWarm', 'extendCool']) {
        const x = wake[k];
        if (x.mode === mode && ['mode', 't', 'f', 'd'].some(key => x[key] !== old[k][key]))
          return {
            source: k,
            x,
          };
      }
      return {
        source: 'default',
        x: defaults[mode],
      };
    }
    function wakeActionText(k, presets = s.wakePresets) {
      if (k === 'off') return 'Off';
      const x = presets[k];
      const snooze = k === 'warm' || k === 'cool';
      const action = snooze
        ? 'Snooze ' + (x.mode === 'heat' ? 'warm' : names[x.mode].toLowerCase())
        : 'Extend · ' + names[x.mode];
      return action + ' ' + x.d + 'm';
    }
    function makeWakePrompt(name, at, locked = false) {
      return {
        name,
        at,
        locked,
        device: s.device,
        owner: s.run?.id ?? null,
        presets: copy(s.wakePresets),
        buttons: [...s.wakeButtons],
      };
    }
    function noticeState(k, p = s.wakePrompt) {
      if (
        !p ||
        !s.notifications ||
        !visibleWakeButtons(p.locked).includes(k) ||
        (p.buttons && !p.buttons.includes(k)) ||
        (p.device != null && p.device !== s.device) ||
        s.now < p.at ||
        s.now >= p.at + 60
      )
        return 'inactive';
      if (k === 'off') return 'current';
      if (s.run && p.owner !== s.run.id) return 'inactive';
      const old = p.presets?.[k],
        current = s.wakePresets[k];
      return old && ['mode', 't', 'f', 'd'].some(key => current[key] !== old[key]) ? 'changed' : 'current';
    }
    function recallCheck(mode) {
      const d = device(),
        x = d.memory[mode],
        bad = x && recallLimits(x);
      if (!bad) return null;
      const token = JSON.stringify([s.session, s.device, s.revision, mode, rememberedFields(d, mode), x]);
      return {
        mode,
        token,
        x: copy(x),
        ...bad,
      };
    }
    function saveRecallChoice(f, choice) {
      const current = recallCheck(f.mode),
        x = current?.options[choice];
      if (
        !current ||
        !x ||
        current.token !== f.token ||
        queue ||
        changingFan ||
        !Object.hasOwn(current.options, choice)
      )
        return 'The tile changed. Review it again.';
      writeMemory(device(), x);
      return '';
    }
    // The link is explicit in this preview. Older demo saves keep their own Quick values.
    function useExtension(key, wake = s.wakePresets) {
      const resolved = quickChoice(key, wake);
      return {
        value: resolved.x,
        source: resolved.source,
      };
    }
    function updateQuickSources(key, x, wake, follow = false) {
      const before = {
        ...s.quick,
      };
      const linked = new Set(s.linkedQuick || []);
      if (wake) s.wakePresets[key] = copy(x);
      else {
        if (follow && key !== 'turbo') linked.add(key);
        else linked.delete(key);
        s.quick[key] = copy(x);
      }
      if (linked.size) s.linkedQuick = [...linked];
      else delete s.linkedQuick;
      for (const m of linked) s.quick[m] = copy(useExtension(m).value);
      if (JSON.stringify(s.quick) !== JSON.stringify(before)) applyQuickControls(before);
    }
    // === Reminders ===
    // Bedtime reminders follow the profile at the actual bedtime. The same check
    // chooses a candidate and validates it when the simulated clock reaches it.
    // The raw phone instant, Android's rounded label and the BedJet step minute
    // are distinct. This comparison changes only the simulator's one-night choice.
    function alarmMinutes(minute, seconds) {
      if (!Number.isSafeInteger(minute) || !Number.isInteger(seconds) || seconds < 0 || seconds >= 60)
        throw Error('Alarm time');
      return {
        instant: minute * 60 + seconds,
        label: minute + (seconds >= 30 ? 1 : 0),
        ordinary: minute,
        aligned: minute + (seconds > 0 ? 1 : 0),
        phone: hm(minute) + ':' + pad(seconds),
      };
    }
    function bedtimeCandidate(now, lead, weekly, chosen, legacy = false, eligible = () => true) {
      const expires = (day(now - 720) + 1) * 1440 + 720;
      let result = null;
      for (let d = day(now + lead); d <= day(now + lead) + 7; d++) {
        const midnight = d * 1440,
          base = weekly(dow(midnight));
        const profileAtMinute = at => (chosen && at < expires ? chosen : base);
        for (const p of legacy ? [profileAtMinute(midnight + 720)] : [base, chosen]) {
          if (!p) continue;
          const at = midnight + p.bed,
            due = at - lead,
            ok = profileAtMinute(at)?.id === p.id;
          if ((legacy || ok) && due > now && eligible(at) && (!result || due < result.due))
            result = {
              at,
              due,
              ok,
              id: p.id,
              name: p.name,
            };
        }
        if (result) return result;
      }
      return null;
    }
    function nextBedReminder(now = s.now, legacy = false) {
      // Resolve a weekly profile by calendar date. Suppress duplicates by the same
      // noon-to-noon period as Tonight. Respect an older date-only claim until a new one is made.
      const eligible = at =>
        legacy || (s.lastBedNight == null ? s.lastBedDate !== day(at) : s.lastBedNight !== day(at - 720));
      return bedtimeCandidate(now, s.remindLead ?? 30, profileOn, findProfile(s.profileId), legacy, eligible);
    }
    function clockReminder(key, bed, lead) {
      const config = clockCases[key] || clockCases.ordinary;
      const elapsed = 30 + bed - (bed >= 120 ? config.delta : 0);
      const bedtime = localClock(config, elapsed),
        due = localClock(config, elapsed - lead);
      return {
        bedtime,
        due,
        config,
        elapsed,
        shifted: bedtime.minute !== hm(bed),
        overlap: config.delta < 0 && bed >= 60 && bed < 120,
      };
    }
    // Keep a reminder when there is no confirmed full night. A short session or
    // a stale reading cannot stand in for tonight’s programme.
    function hasConfirmedNight(r = s.run, now = s.now, confirmed = reporting()) {
      return !!(
        confirmed &&
        r?.type === 'night' &&
        !r.untracked &&
        !r.test &&
        !r.pending &&
        r.actualEnd == null &&
        r.start <= now &&
        now < r.end
      );
    }
    function checkBedReminder() {
      if (!s.reminder || !s.notifications || hasConfirmedNight()) {
        s.reminded = false;
        return;
      }
      if (s.reminded && (s.now >= s.reminded.until || s.reminded === true)) s.reminded = false;
      if (s.remindByProfile) {
        const next = nextBedReminder(s.now - 1);
        if (next?.due !== s.now || !next.ok) return;
        s.lastBedNight = day(next.at - 720);
        delete s.lastBedDate;
        s.reminded = {
          at: s.now,
          until: next.at + 120,
          label: next.name + ' · bedtime ' + dh(next.at),
        };
        addAlert('Bedtime reminder · ' + next.name);
      } else if (tod(s.now) === s.remindAt) {
        s.reminded = {
          at: s.now,
          until: s.now + 120,
          label: 'Your planned night is ready.',
        };
        addAlert('Bedtime reminder');
      }
    }
    function promptForAuto(plan) {
      if (
        !s.auto.enabled ||
        !s.auto.remind ||
        !s.notifications ||
        s.run ||
        !plan?.p ||
        plan.reason ||
        plan.at <= s.now ||
        plan.at > s.now + 30
      )
        return null;
      const key = JSON.stringify([plan.key, plan.at, plan.wake, s.auto.profile, plan.p.name, plan.p.end, s.slot]);
      return {
        at: plan.at,
        key,
        name: plan.p.name,
      };
    }
    function checkAutoReminder(plan) {
      const offer = promptForAuto(plan);
      if (!offer || offer.key !== s.startPrompt?.key) s.startPrompt = null;
      if (!offer || offer.key === s.dismissedStart) return;
      s.startPrompt = offer;
      if (offer.key === s.lastStartNotice) return;
      s.lastStartNotice = offer.key;
      addAlert('Auto-start at ' + hm(offer.at) + ' · ' + offer.name);
    }
    function activeAutoPrompt() {
      if (!s.startPrompt) return null;
      const next = promptForAuto(autoPlan());
      return s.startPrompt.key === next?.key ? next : null;
    }
    function noonProfileAt(at) {
      return (day(s.now - 720) === day(at - 720) && findProfile(s.profileId)) || profileAt(at);
    }
    function changedNapOpening(ticket) {
      return !!ticket?.reviewedOpening && noonProfileAt(ticket.at)?.id !== ticket.reviewedOpening;
    }
    function openingAt(nap, at) {
      if (nap.opening === 'custom') return null;
      return nap.opening === '@start' ? noonProfileAt(at) : findProfile(nap.opening);
    }
    // A rounded display value cannot be used as the phone instant.
    // Align a single occurrence only, while retaining the original sample alarm time.
    function alignmentFor(start, t, source) {
      return s.alarmSeconds > 0 &&
        Number.isInteger(t) &&
        t === s.alarm &&
        source === s.alarmSource &&
        (s.run?.alignedAt ?? s.alignedAt) === nextAt(start, t)
        ? 1
        : 0;
    }
    function alignmentAllowed(t, source, change) {
      const p = change.after;
      if (
        !Number.isInteger(t) ||
        !p ||
        change.held ||
        p.type !== 'night' ||
        p.error ||
        p.untracked ||
        p.temp ||
        p.needsWake ||
        p.missing?.length
      )
        return false;
      const at = nextAt(p.start, t),
        rule = p.rule || wakeRule(p.profile, p.start);
      return (
        p.wake === at + 1 &&
        p.wake > s.now &&
        p.source === 'Phone alarm' &&
        wakeAccepted(t, p.start, rule, source) &&
        wakeAccepted(tod(t + 1), p.start, rule, source) &&
        p.wake - p.start <= 1080
      );
    }
    // === Comfort model ===
    // A small temporary Cool adjustment. It can end at, but never cross,
    // the next scheduled boundary. The underlying programme is unchanged.
    // Bind a live drag to its original programme and control. A local fan ramp
    // may move between ticks, so compare its requested destination, not each tick.
    function releaseIdentity(key) {
      if (!['manual.t', 'manual.f', 'stage.t', 'stage.f'].includes(key)) return '';
      const r = s.run,
        m = s.manual,
        fan = changingFan?.m === m ? changingFan?.target : m?.f;
      return JSON.stringify([
        key,
        s.device,
        s.session,
        s.revision,
        s.link,
        reporting(),
        s.now,
        r?.id,
        active()?.key,
        r?.untracked,
        r?.temp?.until,
        r?.quietCap,
        ui.form?.key,
        ui.stepKey,
        ui.focus,
        ui.page,
        ui.modal,
        m?.verified,
        m?.mode,
        m?.once,
        m?.t,
        fan,
        m?.end,
        m?.temperatureBounds,
        m || r ? null : [device().draft.t, device().draft.f, s.profileId, s.edits],
      ]);
    }
    function releaseCurrent(key, identity) {
      return !identity || releaseIdentity(key) === identity;
    }
    function softerChoice(r = s.run, drop = 10) {
      const x = r && active(r);
      if (
        !r ||
        r !== s.run ||
        r.type !== 'night' ||
        r.temp ||
        r.untracked ||
        !reporting() ||
        !x ||
        x.mode !== 'cool' ||
        ![5, 10].includes(drop)
      )
        return null;
      const minimum = r.profile.min || 5,
        fan = x.f - drop;
      if (fan < minimum || s.now >= wakeStart(r) || x.until - s.now < 2) return null;
      let d = Math.min(10, x.until - s.now);
      while (d >= 2 && temporaryIssue(r, d)) d--;
      if (d < 2) return null;
      const step = {
        ...ph('cool', x.t, fan, d),
        at: s.now,
        until: s.now + d,
      };
      if (firstSilentConflict(r, s.now, step.until)) return null;
      const back = active(r, step.until);
      if (!back || back.mode === 'turbo') return null;
      return {
        from: x.f,
        drop,
        step,
        back,
        token: grantKey(r, [step]),
      };
    }
    function applySofter(offer) {
      const next = offer && softerChoice(s.run, offer.drop);
      if (!next || next.token !== offer.token)
        return 'The programme or connection changed. Review the current step again.';
      return enterTemporary(s.run, [next.step]);
    }
    // Offer a split only before starting. Never overwrite an after-wake edit,
    // extend the night, or introduce any airflow into the 0% interval.
    function fanShortcut(p, x) {
      if (editReason(p, x)) return null;
      if (x.mode !== 'pause') return null;
      const source = original(x);
      if (!source?.f || source.mode === 'pause') return null;
      const limit = stageFanMax(p, x),
        value = Math.min(limit, source.f);
      if (value < (p.profile?.min || 5) || value % 5) return null;
      return {
        value,
        change: {
          paused: false,
        },
        limited: source.f > limit,
      };
    }
    // === Preview files ===
    const palette = {
      midnight: ['Midnight Ink', '#0b0d18', '#1b1d2b', '#252735', '#bc97ff', '#d7c7ff'],
      forest: ['Forest', '#08120e', '#13251c', '#203329', '#87dfad', '#afefcb'],
      plum: ['Plum', '#120a18', '#24142e', '#332042', '#daa6ff', '#e9ceff'],
      graphite: ['Graphite', '#000000', '#171719', '#242528', '#dddfe6', '#eceff8'],
      rust: ['Autumn Rust', '#160d09', '#291b15', '#382520', '#ffb35c', '#ffd5a2'],
      storm: ['Winter Storm', '#0a1016', '#192331', '#213143', '#8fd3ff', '#c4e5ff'],
      overcast: ['Overcast', '#e8edf5', '#f8fbff', '#fff', '#185f98', '#225f9a'],
    };
    const wakeLabels = {
      warm: 'Snooze warm',
      cool: 'Snooze cool',
      extendWarm: 'Warm',
      extendCool: 'Cool',
      off: 'Off',
    };
    // Import only the browser preview's sample format. Validate independently of the corruption check.
    const isMap = x => !!x && typeof x === 'object' && !Array.isArray(x);
    const numIn = (v, a, b, step = 1) => Number.isFinite(v) && v >= a && v <= b && Number.isInteger(v / step);
    const singleDay = v => numIn(v, 0, 1439);
    const safeLabel = v => typeof v === 'string' && v.trim().length > 0 && v.length <= 90;
    const safeId = v => typeof v === 'string' && /^[a-zA-Z][A-Za-z0-9_-]{0,70}$/.test(v) && !(v in Object.prototype);
    const isFan = n => numIn(n, 5, 100, 5);
    const choicesValid = (a, options) =>
      Array.isArray(a) && new Set(a).size === a.length && a.every(x => options.includes(x));
    function safePhase(x) {
      if (!isMap(x) || !Object.hasOwn(temps, x.mode) || !numIn(x.d, 1, 719)) return false;
      if (x.mode === 'pause') return (x.t == null || x.t === 0) && x.f === 0;
      return numIn(x.t, ...temps[x.mode], 0.5) && isFan(x.f) && x.d <= maxTime(x.mode, x.t, x.f);
    }
    function safeMiddle(x) {
      return (
        isMap(x) &&
        Object.hasOwn(defaults, x.mode) &&
        numIn(x.steps, 1, 8) &&
        isFan(x.f) &&
        isFan(x.to) &&
        isFan(x.quietFan) &&
        numIn(x.t, 19, 43, 0.5) &&
        numIn(x.tTo, 19, 43, 0.5) &&
        typeof x.quiet === 'boolean' &&
        numIn(x.settle ?? 30, 0, 180) &&
        numIn(x.rise ?? 40, 0, 180)
      );
    }
    function safeProfile(p) {
      if (
        !isMap(p) ||
        !safeId(p.id) ||
        !safeLabel(p.name) ||
        !['summer', 'winter', 'spring', 'none'].includes(p.season || 'none') ||
        !safeMiddle(p.mid) ||
        !singleDay(p.usual) ||
        !singleDay(p.bed) ||
        !isFan(p.min) ||
        !isFan(p.max) ||
        p.min > p.max ||
        !numIn(p.tmin, 19, 43, 0.5) ||
        !numIn(p.tmax, p.tmin, 43, 0.5)
      )
        return false;
      if (!['alarm', 'protect', 'star', 'repeat', 'guarded'].every(k => !(k in p) || typeof p[k] === 'boolean'))
        return false;
      if (![p.start, p.wake, p.after].every(a => Array.isArray(a) && a.length <= 32 && a.every(safePhase)))
        return false;
      return !compile(p, p.bed, nextAt(p.bed, p.usual)).error;
    }
    function goodConfiguration(cfg) {
      const ref = fresh();
      if (!isMap(cfg) || Object.keys(cfg).some(k => !savedKeys.includes(k))) return false;
      if (
        !Array.isArray(cfg.profiles) ||
        !cfg.profiles.length ||
        cfg.profiles.length > 150 ||
        !cfg.profiles.every(safeProfile)
      )
        return false;
      const ids = cfg.profiles.map(p => p.id);
      if (
        new Set(ids).size !== ids.length ||
        !ids.includes(cfg.fallback) ||
        !Array.isArray(cfg.weekly) ||
        cfg.weekly.length !== 7 ||
        !cfg.weekly.every(x => x === '' || ids.includes(x))
      )
        return false;
      const v = {
          ...ref,
          ...cfg,
        },
        a = v.auto,
        n = v.nap;
      if (!Object.keys(cfg).every(k => typeof ref[k] !== 'boolean' || typeof cfg[k] === 'boolean')) return false;
      if (
        !Object.hasOwn(palette, v.theme) ||
        !Object.hasOwn(palette, v.dayTheme) ||
        !['light', 'system', 'dark', 'scheduled'].includes(v.themeMode) ||
        !singleDay(v.from) ||
        !singleDay(v.to) ||
        !singleDay(v.remindAt) ||
        !numIn(v.remindLead, 0, 120) ||
        !singleDay(v.guardUsual) ||
        !numIn(v.slot, 1, 3) ||
        ![7, 30, 90, 365].includes(v.historyDays)
      )
        return false;
      if (
        !Array.isArray(v.guard) ||
        v.guard.length !== 2 ||
        !v.guard.every(singleDay) ||
        !isMap(v.wakeRules) ||
        !Object.entries(v.wakeRules).every(
          ([day, r]) => /^[0-6]$/.test(day) && [r.low, r.high, r.usual].every(singleDay) && validWakeRule(r)
        )
      )
        return false;
      if (
        !isMap(a) ||
        (!ids.includes(a.profile) && (a.profile !== null || a.enabled !== false)) ||
        !['fixed', 'before'].includes(a.rule) ||
        !['alarm', 'usual', 'specific'].includes(a.wake) ||
        !['ask', 'usual', 'skip'].includes(a.fallback) ||
        ![a.at, a.specific].every(singleDay) ||
        !numIn(a.before, 60, 1080, 30) ||
        !choicesValid(a.days, [0, 1, 2, 3, 4, 5, 6]) ||
        !numIn(a.device, 0, 1) ||
        !isMap(a.perDay || {}) ||
        !Object.entries(a.perDay || {}).every(
          ([k, r]) => /^[0-6]$/.test(k) && singleDay(r.at) && numIn(r.before, 60, 1080, 30)
        )
      )
        return false;
      if (
        !isMap(n) ||
        !['duration', 'end', 'alarm'].includes(n.kind) ||
        !['custom', '@start', ...ids].includes(n.opening) ||
        !numIn(n.cap, 1, 600) ||
        !singleDay(n.end) ||
        !isFan(n.fan) ||
        !isFan(n.tailFan) ||
        !numIn(n.tailTemp, 19, 31, 0.5) ||
        !numIn(n.extra, 1, 60) ||
        !['heat', 'cool', 'long_heat', 'dry'].includes(n.fillMode ?? 'cool') ||
        !numIn(n.fillT ?? 22, ...temps[n.fillMode ?? 'cool'], 0.5) ||
        !Array.isArray(n.steps ?? []) ||
        (n.steps || []).length > 32 ||
        !(n.steps || []).every(x => safePhase(x) && (x.skipFrom == null || !!skippedNapSource(x)))
      )
        return false;
      if (
        !Array.isArray(v.presets) ||
        v.presets.length > 150 ||
        !v.presets.every(
          p =>
            safeLabel(p.name) &&
            (!p.id || safeId(p.id)) &&
            Array.isArray(p.steps) &&
            p.steps.length > 0 &&
            p.steps.length <= 32 &&
            p.steps.every(safePhase)
        )
      )
        return false;
      const clocks = ['google', 'samsung', 'third'];
      if (
        !['clock', 'one', 'none'].includes(v.alarmRule) ||
        !clocks.includes(v.singleClock) ||
        !choicesValid(v.alarmApps, clocks) ||
        !['ask', 'ignore', 'always'].includes(v.unnamed)
      )
        return false;
      if (!choicesValid(v.wakeButtons, Object.keys(wakeLabels)) || v.wakeButtons.length > 3 || !numIn(v.boost, 10, 30))
        return false;
      for (const [group, built] of [
        [v.wakePresets, wakeDefaults()],
        [v.quick, defaults],
      ])
        if (
          !isMap(group) ||
          Object.keys(group).length !== Object.keys(built).length ||
          !Object.keys(built).every(
            k =>
              safePhase(group[k]) &&
              (group === v.wakePresets
                ? ['heat', 'cool', 'long_heat', 'dry'].includes(group[k].mode)
                : group[k].mode === built[k].mode)
          )
        )
          return false;
      if (!choicesValid(v.linkedQuick || [], ['heat', 'long_heat', 'cool', 'dry'])) return false;
      for (const m of v.linkedQuick || []) {
        const next = useExtension(m, v.wakePresets).value;
        if (['mode', 't', 'f', 'd'].some(k => next[k] !== v.quick[m][k])) return false;
      }
      return (
        typeof v.widgetSize === 'string' &&
        /^[1-4]x[1-5]$/.test(v.widgetSize) &&
        safeId(v.widgetAction) &&
        Array.isArray(v.widgetButtons) &&
        v.widgetButtons.length <= 250 &&
        v.widgetButtons.every(safeId) &&
        v.widgetButtons.includes('off') &&
        ['app', 'light', 'dark'].includes(v.widgetPalette) &&
        choicesValid(v.order, ref.order) &&
        v.order.length === ref.order.length
      );
    }
    function safeStoredNight(r) {
      const minute = n => Number.isInteger(n) && Math.abs(n) <= 1e8;
      // Playback spans can cover several programme steps. They are observations, never commands.
      const checkPlayback = (x, i, list) =>
        isMap(x) &&
        minute(x.at) &&
        numIn(x.d, 1, 24000) &&
        x.at >= (i ? list[i - 1].at + list[i - 1].d : r.start) &&
        x.at + x.d <= r.actualEnd &&
        typeof x.temporary === 'boolean' &&
        safePhase({
          ...x,
          d: 1,
        });
      // Two sorted lists, checked in one pass. An observed step cannot occupy a stopped interval.
      let span = 0;
      const checkBreak = (x, i, list) => {
        if (
          !isMap(x) ||
          !minute(x.at) ||
          !numIn(x.d, 1, 24000) ||
          x.at < (i ? list[i - 1].at + list[i - 1].d : r.start) ||
          x.at + x.d > r.actualEnd
        )
          return false;
        const p = r.playback || [];
        while (span < p.length && p[span].at + p[span].d <= x.at) span++;
        return span === p.length || p[span].at >= x.at + x.d;
      };
      const checkRev = v =>
        minute(v.start) &&
        minute(v.wake) &&
        minute(v.end) &&
        v.end > v.start &&
        Array.isArray(v.stages) &&
        v.stages.length > 0 &&
        v.stages.length <= 32 &&
        v.stages.every(x => safePhase(x) && minute(x.at) && Object.hasOwn(phaseNames, x.phase));
      return (
        isMap(r) &&
        /^(?:r|sample)\d{1,12}$/.test(r.key) &&
        safeLabel(r.name) &&
        ['night', 'nap', 'preset'].includes(r.type) &&
        (!r.profileId || safeId(r.profileId)) &&
        minute(r.actualEnd) &&
        r.actualEnd >= r.start &&
        typeof r.finished === 'boolean' &&
        numIn(r.elapsed, 0, 24000) &&
        (r.asleep == null || numIn(r.asleep, 0, 24000)) &&
        (r.endState == null || ['confirmed', 'unknown'].includes(r.endState)) &&
        (r.observedStandby == null ||
          (r.endState === 'unknown' && minute(r.observedStandby) && r.observedStandby >= r.actualEnd)) &&
        checkRev(r) &&
        Array.isArray(r.events) &&
        r.events.every(x => minute(x.at) && typeof x.detail === 'string') &&
        (r.playback == null ||
          (Array.isArray(r.playback) && r.playback.length <= 24000 && r.playback.every(checkPlayback))) &&
        (r.interruptions == null ||
          (Array.isArray(r.interruptions) && r.interruptions.length <= 24000 && r.interruptions.every(checkBreak))) &&
        Array.isArray(r.revisions) &&
        r.revisions.length <= 1500 &&
        r.revisions.every(checkRev)
      );
    }
    const byteLimit = 6000000;
    function exceedsBudget(raw) {
      if (typeof raw !== 'string' || raw.length > byteLimit) return true;
      if (raw.length <= byteLimit / 3) return false;
      let bytes = 0;
      for (const ch of raw) {
        const n = ch.codePointAt(0);
        bytes += n < 128 ? 1 : n < 2048 ? 2 : n < 65536 ? 3 : 4;
        if (bytes > byteLimit) return true;
      }
      return false;
    }
    function parseFile(raw) {
      if (exceedsBudget(raw)) throw Error('size');
      const file = JSON.parse(raw, (key, v) => {
        if (['__proto__', 'constructor', 'prototype'].includes(key)) throw Error('key');
        return v;
      });
      if (file?.preview === true && safeProfile(file.profile)) {
        const p = file.profile,
          cfg = localSettings(fresh());
        cfg.profiles = [p];
        cfg.weekly = days.map(() => p.id);
        cfg.auto.profile = p.id;
        cfg.fallback = p.id;
        return {
          data: archiveSettings(cfg),
          profile: true,
        };
      }
      if (
        !verifyBackup(file) ||
        !goodConfiguration(file.meta.settings) ||
        typeof file.meta.partial !== 'boolean' ||
        !Number.isSafeInteger(file.meta.n) ||
        file.meta.n < 0 ||
        (file.meta.partial && file.meta.n !== 0) ||
        !file.parts.every(x => x.part.length > 0 && x.part.every(safeStoredNight))
      )
        throw Error('data');
      const ids = file.parts.flatMap(p => p.part.map(x => x.key));
      if (new Set(ids).size !== ids.length) throw Error('duplicates');
      const feedback = file.meta.checkins ?? [];
      if (
        !Array.isArray(feedback) ||
        !feedback.every(
          x =>
            ids.includes(x.key) &&
            safeLabel(x.name) &&
            ['Too hot', 'Just right', 'Too cold'].includes(x.feel) &&
            ['', 'Cloud Sheet', 'Under duvet'].includes(x.bedding)
        )
      )
        throw Error('checkins');
      return {
        data: file,
        profile: false,
      };
    }
    // === Render ===
    const icons = {
      airflow: '<path d="M3,7h10c4,0 4,-5 1,-5 M2,12h16c4,0 4,-5 1,-5 M4,17h9c4,0 4,5 1,5" stroke-width="1.8" />',
      alarm:
        '<path d="M5,13 a7,7 0,1 0,14,0 a7,7 0,1 0,-14,0 Z" stroke-width="2" /><path d="M12 10v3l2 2M4 5l3-2M20 5l-3-2" stroke-width="2" />',
      bell: '<path d="M6 16V11a6 6 0 0 1 12 0v5l2 2H4zM10 21h4" stroke-width="2" />',
      box: '<path d="M3 7h18v13H3zM3 7l2-4h14l2 4M10 11h4" stroke-width="2" />',
      bt: '<path d="m7 7 10 10-5 4V3l5 4L7 17" stroke-width="2" />',
      check: '<path d="m5 12 5 5 9-10" stroke-width="2.4" />',
      chevron_down: '<path d="M6 9l6 6 6-6" stroke-width="2" />',
      chevron_next: '<path d="M9,5 L16,12 L9,19" stroke-width="1.75" />',
      chevron_up: '<path d="M6 15l6-6 6 6" stroke-width="2" />',
      cool: '<path d="M12 2v20M3.3 7l17.4 10M3.3 17L20.7 7M9 4l3 2 3-2M9 20l3-2 3 2" stroke-width="2" />',
      copy: '<path d="M10,8 H18 A2,2 0,0 1,20,10 V18 A2,2 0,0 1,18,20 H10 A2,2 0,0 1,8,18 V10 A2,2 0,0 1,10,8 Z" stroke-width="2" /><path d="M16 8V5a1 1 0 0 0-1-1H5a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h3" stroke-width="2" />',
      dry: '<path d="M3 8h11a3 3 0 1 0-3-3M3 12h16a3 3 0 1 1-3 3M3 16h8" stroke-width="2" />',
      edit: '<path d="M4 20h4L19 9l-4-4L4 16zM14 6l4 4" stroke-width="2" />',
      fav: '<path d="m12 3 2.7 5.6 6.1.8-4.5 4.2 1.1 6L12 16.8 6.6 19.6l1.1-6L3.2 9.4l6.1-.8z" stroke-width="2" />',
      gear: '<path d="M9,12 a3,3 0,1 0,6,0 a3,3 0,1 0,-6,0 Z" stroke-width="2" /><path d="M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1 7 17M17 7l2.1-2.1" stroke-width="2" />',
      grip: '<path d="M7.4,6 a1.6,1.6 0,1 0,3.2,0 a1.6,1.6 0,1 0,-3.2,0 Z" stroke-width="0" fill="currentColor" /><path d="M13.4,6 a1.6,1.6 0,1 0,3.2,0 a1.6,1.6 0,1 0,-3.2,0 Z" stroke-width="0" fill="currentColor" /><path d="M7.4,12 a1.6,1.6 0,1 0,3.2,0 a1.6,1.6 0,1 0,-3.2,0 Z" stroke-width="0" fill="currentColor" /><path d="M13.4,12 a1.6,1.6 0,1 0,3.2,0 a1.6,1.6 0,1 0,-3.2,0 Z" stroke-width="0" fill="currentColor" /><path d="M7.4,18 a1.6,1.6 0,1 0,3.2,0 a1.6,1.6 0,1 0,-3.2,0 Z" stroke-width="0" fill="currentColor" /><path d="M13.4,18 a1.6,1.6 0,1 0,3.2,0 a1.6,1.6 0,1 0,-3.2,0 Z" stroke-width="0" fill="currentColor" />',
      heart: '<path d="M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z" stroke-width="2" />',
      heat: '<path d="M12 3c1 3.5 5 5.5 5 10a5 5 0 0 1-10 0c0-2.4 1.3-3.8 2.5-5 .3 1.6 1 2.6 2 3 0-3 0-5.5.5-8z" stroke-width="2" />',
      import: '<path d="M12 3v12M7 10l5 5 5-5M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6" stroke-width="2" />',
      info: '<path d="M3,12 a9,9 0,1 0,18,0 a9,9 0,1 0,-18,0 Z" stroke-width="2" /><path d="M12 11v6M12 7.5v.01" stroke-width="2" />',
      list: '<path d="M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01" stroke-width="2" />',
      long_heat: '<path d="M5,18c-3,-4 3,-7 0,-11 M11,18c-3,-4 3,-7 0,-11 M17,18c-3,-4 3,-7 0,-11" stroke-width="2" />',
      moon: '<path d="M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z" stroke-width="2" />',
      off: '<path d="M12 3v8M6.3 6.5a8 8 0 1 0 11.4 0" stroke-width="2" />',
      ramp: '<path d="M3 18 10 11l4 4 7-7M15 8h6v6" stroke-width="2" />',
      refresh: '<path d="M20 12a8 8 0 1 1-2.3-5.7M20 4v5h-5" stroke-width="2" />',
      remote:
        '<path d="M8 2h8a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z" stroke-width="2" /><path d="M12 6.5v0.01M9.5 11h5M9.5 14.5h5M9.5 18h5" stroke-width="2" />',
      share: '<path d="M12 15V3M7 8l5-5 5 5M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6" stroke-width="2" />',
      shield: '<path d="M12 3 4 6v6c0 5 3.5 8 8 9 4.5-1 8-4 8-9V6z" stroke-width="2" />',
      sun: '<path d="M8,12 a4,4 0,1 0,8,0 a4,4 0,1 0,-8,0 Z" stroke-width="2" /><path d="M12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.4 1.4M17.6 17.6 19 19M5 19l1.4-1.4M17.6 6.4 19 5" stroke-width="2" />',
      trash: '<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13" stroke-width="2" />',
      turbo: '<path d="M13 2 4 14h7l-1 8 9-12h-7z" stroke-width="2" />',
    };
    const icon = (k, cls = '') =>
      `<svg class="${cls}" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round">${icons[k] || icons.moon}</svg>`;
    const btn = (action, text, cls = 'outline', extra = '') =>
      `<button type="button" class="${cls}" data-act="${esc(action)}" ${extra}>${text}</button>`;
    const ib = (a, n, l) => btn(a, icon(n), 'icon', 'aria-label="' + esc(l) + '" title="' + esc(l) + '"');
    const btns = (...buttons) => '<div class="actions">' + buttons.join('') + '</div>',
      offIf = x => (x ? 'disabled' : '');
    const info = t => (t ? '<small>' + t + '</small>' : '');
    const jump = (act, k, title, sub = '', c = '') =>
      btn(act, icon(k) + '<div class="grow">' + title + info(sub) + '</div>' + icon('chevron_next'), 'item ' + c);
    const metric = (l, v) => '<div class="metric"><span>' + l + '</span><b>' + v + '</b></div>';
    const stats = (...items) =>
      '<div class="stats">' + items.map(([a, b]) => '<div>' + info(a) + '<b>' + b + '</b></div>').join('') + '</div>';
    const heading = (t, r = '', sub = '') =>
      '<div class="headrow"><div><h2>' + t + '</h2>' + info(sub) + '</div>' + r + '</div>';
    const card = (t, body, right = '', sub = '') =>
      '<section class="panel">' + (t ? heading(t, right, sub) : '') + body + '</section>';
    const note = (title, sub = '', tone = '') =>
      '<div class="notice ' + tone + '"><b>' + title + '</b>' + info(sub) + '</div>';
    const pill = (t, c = '') => '<span class="caps ' + c + '">' + t + '</span>';
    const line = t => '<div class="rule">' + t + '</div>';
    const top = (title, r = '', back = 'back') =>
      '<div class="navrow">' + (back ? ib(back, 'chevron_next', 'Back') : '') + '<h1>' + title + '</h1>' + r + '</div>';
    const summary = (title, body) =>
      '<details><summary>' + title + '</summary><div class="stack">' + body + '</div></details>';
    const pageTitle = (t, act = '') => top(t, act, '');
    const items = opts => opts.map(o => (Array.isArray(o) ? o : [o, o]));
    const htmlField = (l, c, h = '', cl = '') =>
      '<label class="field ' + cl + '"><span>' + l + info(h) + '</span>' + c + '</label>';
    const toggle = (k, l, v, h = '', disable = false) =>
      htmlField(
        l,
        `<input type="checkbox" role="switch" data-field="${k}" ${v ? 'checked' : ''} ${offIf(disable)}>`,
        h
      );
    const select = (k, l, v, opts, h = '') =>
      htmlField(
        l,
        `<select data-field="${k}" aria-label="${esc(l)}">${items(opts)
          .map(
            ([id, t]) => `<option value="${esc(id)}" ${String(id) === String(v) ? 'selected' : ''}>${esc(t)}</option>`
          )
          .join('')}</select>`,
        h
      );
    const timeField = (k, l, v, h = '') =>
      htmlField(l, `<input type="time" data-field="${k}" aria-label="${esc(l)}" value="${hm(v)}" required>`, h);
    const textField = (k, l, v, h = '') =>
      htmlField(
        l,
        `<input data-field="${k}" type="text" value="${esc(v)}" maxlength="40" autocomplete="off">`,
        h,
        'blockfield'
      );
    const selectTime = (k, l, v, values) =>
      select(
        k,
        l,
        v,
        [...new Set([...values, v])].sort((a, b) => a - b).map(n => [n, duration(n)])
      );
    const choose = (k, v, opts, c = 'seg') =>
      '<div class="' +
      c +
      '">' +
      items(opts)
        .map(([val, label]) =>
          btn('pick:' + k + ':' + val, esc(label), v == val ? 'picked' : '', 'aria-pressed="' + (v == val) + '"')
        )
        .join('') +
      '</div>';
    const formatVal = (v, unit) =>
      unit === 'clock' ? hm(+v) : unit === 'temp' ? temp(+v) : unit === 'min' ? duration(+v) : v + unit;
    const range = (
      k,
      l,
      v,
      min,
      max,
      step,
      unit = '',
      tone = '',
      disabled = false,
      floor = 0,
      context = '',
      timerLimit = null
    ) => {
      if (min >= max) return metric(l, formatVal(min, unit));
      v = clamp(v, min, max);
      const pct = (100 * (v - min)) / (max - min),
        silent = k === 'stage.f' || (k === 'f.x.f' && min === 0),
        scale = k.startsWith('manual.') || silent;
      const remote = tone !== 'bedsideMeter' && (k === 'manual.t' || k === 'manual.f');
      const restriction = timerLimit
        ? shortDuration(timerLimit.minutes) + ' max ' + formatVal(timerLimit.value, unit)
        : '';
      const note = restriction ? '<span class="heatLimit">' + restriction + '</span>' : '';
      const ends = scale
        ? '<span class="meterEnds"><span>' +
          formatVal(min, unit) +
          (silent ? ' · No airflow' : '') +
          '</span>' +
          note +
          '<span>' +
          (remote && !timerLimit ? 'Max ' : '') +
          formatVal(max, unit) +
          '</span></span>'
        : '';
      const tick = timerLimit ? '<em class="timeMark" style="--limit:' + timerLimit.fraction + '"></em>' : '';
      const reading = '<output>' + formatVal(v, unit) + '</output>';
      const current = remote && !disabled ? inlineValue(k, v, unit, reading) : reading;
      return (
        '<label class="meter ' +
        tone +
        (disabled ? ' dim' : '') +
        '" style="--pct:' +
        pct +
        '%"><span class="meterTitle"><span>' +
        l +
        (context ? '<small class="fanContext">' + esc(context) + '</small>' : '') +
        '</span>' +
        current +
        '</span><span class="railBox" aria-hidden="true"><i></i>' +
        tick +
        '</span><input type="range" aria-label="' +
        esc((context ? l + ' · ' + context : l) + (restriction ? ' · ' + restriction : '')) +
        '" aria-valuetext="' +
        esc(formatVal(v, unit)) +
        '" data-field="' +
        k +
        '" data-unit="' +
        unit +
        '" data-floor="' +
        floor +
        '" min="' +
        min +
        '" max="' +
        max +
        '" step="' +
        step +
        '" value="' +
        v +
        '" ' +
        offIf(disabled) +
        '>' +
        ends +
        '</label>'
      );
    };
    const stepper = range;
    const durationInput = (k, v, cap) =>
      '<label class="field"><span>Type minutes</span><input aria-label="Type minutes" inputmode="numeric" type="number" data-field="durationEdit" data-dest="' +
      k +
      '" min="1" max="' +
      cap +
      '" step="1" value="' +
      v +
      '"></label>';
    const alerts = () => (s.status ? note(esc(s.status.head), esc(s.status.detail), s.status.tone) : '');
    const profOpts = () => s.profiles.map(p => [p.id, p.name]);
    const modeOpts = (pause = true) =>
      ['cool', 'heat', 'long_heat', 'dry', 'turbo', ...(pause ? ['pause'] : [])].map(k => [k, names[k]]);
    const strip = xs =>
      '<div class="timeline" aria-hidden="true">' +
      xs.map(x => `<i class="${x.mode}" style="--n:${x.d}"></i>`).join('') +
      '</div>';
    const niceMode = x => (x.mode === 'pause' ? 'Skip' : x.mode === 'long_heat' ? 'Long' : names[x.mode]);
    const slotName = x => phaseNames[x.phase] || 'Step';
    const screenMap = {},
      handlers = {},
      sheetMap = {},
      fields = {};
    const tabs = [
      ['tonight', 'moon', 'Tonight'],
      ['remote', 'remote', 'Remote'],
      ['profiles', 'list', 'Profiles'],
      ['settings', 'sun', 'Settings'],
    ];
    function newUI() {
      return {
        page: 'tonight',
        tab: 'tonight',
        trail: [],
        modal: null,
        form: {},
        focus: null,
        detail: false,
        guideFilter: 'all',
        sample: null,
        days: 7,
        tracker: 'both',
        interval: 'night',
        compare: false,
        damaged: false,
        backupSize: 365,
        rec: 'example',
        rev: 0,
        editor: null,
        fromDay: null,
        reviewDay: 4,
        restoreKind: 'full',
        strategy: 'copy',
        range: null,
        cache: {},
        weekOffset: 0,
      };
    }
    function activePalette() {
      const t = tod(s.now),
        isDay = s.autoTheme
          ? s.from < s.to
            ? t >= s.from && t < s.to
            : t >= s.from || t < s.to
          : s.themeMode === 'light' ||
            (s.themeMode === 'system' && matchMedia('(prefers-color-scheme: light)').matches);
      return isDay ? s.dayTheme : s.theme;
    }
    function applyTheme() {
      const bedside = ui.page === 'bedside' && true,
        key = bedside ? 'graphite' : activePalette();
      const el = document.documentElement,
        values = palette[key] || palette.midnight;
      el.classList.toggle('bedside', bedside);
      el.classList.toggle('readable', !!s.largeType);
      el.classList.toggle('light', key === 'overcast');
      el.classList.toggle('contrast', s.contrast);
      el.classList.toggle('reduce', s.reduce);
      ['base', 'panel', 'surface', 'accent', 'cta'].forEach((k, i) => el.style.setProperty('--' + k, values[i + 1]));
      el.style.setProperty('--on', key === 'overcast' ? '#fff' : '#17132b');
      el.style.setProperty('--tint', 'color-mix(in srgb, var(--accent) 15%, transparent)');
      document.querySelector('meta[name=theme-color]').content = values[1];
    }
    let toastTimer = 0,
      modalLast = '',
      backSync = false;
    function tip(msg, local = false) {
      if (!msg) return;
      const el = by('toast');
      el.dataset.page = local ? ui.page : '';
      el.textContent = msg;
      clearTimeout(toastTimer);
      toastTimer = setTimeout(() => (el.textContent = ''), 3300);
    }
    let openerKey = null,
      returnKey = null;
    function restoreControl() {
      const key = returnKey;
      returnKey = null;
      if (!key || ui.modal) return;
      const scope = by('layout');
      const target = Array.from(scope.querySelectorAll('[data-act],[data-field]')).find(
        x => !x.disabled && x.getClientRects().length && [x.dataset.act, x.dataset.field].includes(key)
      );
      if (target)
        target.focus({
          preventScroll: true,
        });
    }
    function show(kind, form = {}) {
      if (!by('modal').open) {
        const x = document.activeElement?.dataset;
        openerKey = x?.act || x?.field || null;
        returnKey = null;
      }
      ui.modal = kind;
      ui.form = form;
      ui.sheetAlert = '';
      ui.scrollSheet = true;
      if (!by('modal').open) markHistory();
    }
    function closeSheet() {
      ui.resetRequest = null;
      if (ui.modal === 'lake') leaveLake();
      ui.modal = null;
      ui.form = {};
      ui.sheetAlert = '';
      if (by('modal').open) {
        returnKey = openerKey;
        openerKey = null;
        by('modal').close();
      }
    }
    function changePage(next, tab = false) {
      const prev = ui.page;
      if (next !== prev && confirmLeaveEditor(next, tab)) return;
      if (prev === 'remote' && next !== prev) leaveRemote();
      closeSheet();
      ui.resetRequest = null;
      if (tab) {
        ui.trail = [];
        ui.tab = next;
      } else if (prev !== next) ui.trail.push([prev, by('view').scrollTop]);
      if (prev !== next) markHistory();
      ui.page = next;
      ui.scrollPage = 0;
      ui.detail = false;
      ui.focus = null;
      ui.mini = null;
    }
    function backPage() {
      if (ui.modal) {
        closeSheet();
        return;
      }
      if (confirmLeaveEditor('@back')) return;
      if (ui.page === 'remote') leaveRemote();
      let [next, y] = ui.trail.pop() || [ui.tab === ui.page ? 'tonight' : ui.tab, 0];
      ui.page = next;
      if (tabs.some(([k]) => k === next)) ui.tab = next;
      ui.scrollPage = y;
    }
    function markHistory() {
      if (backSync) return;
      try {
        if (!history.state?.nocturne)
          history.pushState(
            {
              nocturne: true,
            },
            ''
          );
      } catch {}
    }
    function goTab(k) {
      changePage(k, true);
    }
    function showError(msg) {
      if (!msg) return false;
      if (ui.modal) ui.sheetAlert = msg;
      else tip(msg);
      return true;
    }
    function header() {
      const air = actual(),
        ts = online() && (!s.run || reporting()) ? temp(air && air.t != null ? half((22.5 + air.t) / 2) : 22.5) : '—';
      return (
        '<div class="headrow">' +
        btn(
          'lakeTap',
          `<i class="mark">${icon('moon')}</i><span class="brandname">Nocturne</span>`,
          'brand',
          'aria-label="Nocturne · Tap eight times for a lake scene"'
        ) +
        btn(
          'clock',
          '<span>' +
            (playing
              ? ui.modal || ui.mini
                ? 'Held'
                : 'Playing'
              : ui.hiddenClock
                ? 'Held'
                : trial
                  ? 'Sample'
                  : 'Demo') +
            '</span>' +
            hm(s.now),
          'simBtn',
          'aria-label="Demo clock ' + hm(s.now) + (ui.hiddenClock ? ', held while away' : '') + '"'
        ) +
        btn(
          'report',
          online()
            ? '<div><small>Air</small>' + ts + '</div><div><small>Room</small>' + temp(22.5) + '</div>'
            : '<div class="warn"><small>' +
                esc(device().name) +
                '</small>' +
                (s.link === 'released' ? 'Released' : 'Offline') +
                '</div>',
          'reading',
          'aria-label="BedJet device report"'
        ) +
        '</div>'
      );
    }
    function pin() {
      let el = by('pin'),
        top = by('view'),
        p = ui.page === 'remote',
        ton = ui.page === 'tonight',
        target = by('stopzone');
      const base = by('header').firstElementChild;
      if (!base || !el) return;
      const stop = target?.querySelector('button[data-act=off]');
      const hidden = !target || (stop || target).getBoundingClientRect().bottom > top.getBoundingClientRect().top;
      if (hidden || (!p && !ton) || (!s.run && !s.manual && !queue && online())) {
        el.hidden = true;
        base.hidden = false;
        return;
      }
      const short = queue
        ? queue.intent
          ? 'Off, then ' + names[queue.intent.mode]
          : 'Turning off…'
        : !online()
          ? 'Last seen ' + hm(device().seen ?? s.now)
          : s.run && !reporting()
            ? 'Output unknown'
            : names[actual()?.mode] || 'Standby';
      const extra = !online()
        ? 'Mode unknown'
        : queue
          ? 'Awaiting standby'
          : s.manual && !s.manual.verified
            ? 'Timer unverified'
            : s.run
              ? 'Off ' + hm(s.run.end)
              : s.manual
                ? duration(s.manual.end - s.now) + ' left'
                : 'Ready';
      const control = !online()
        ? btn('connect', 'Reconnect', 'soft')
        : queue?.intent
          ? btn('discard', 'Cancel', 'outline')
          : btn('off', 'Off', 'dangerfill', offIf(!!queue));
      const markup =
        '<div class="split">' +
        btn(
          'report',
          '<div><b>' + short + '</b>' + info(extra) + '</div>',
          'pinreport',
          'aria-label="BedJet device report"'
        ) +
        btn('clock', hm(s.now), 'simBtn', 'aria-label="Demo clock"') +
        control +
        '</div>';
      if (el.stamp !== markup) {
        panelHTML(el, markup, 'pinned');
        el.stamp = markup;
      }
      base.hidden = true;
      el.hidden = false;
    }
    function drawModal() {
      const d = by('modal'),
        inner = by('sheet');
      if (ui.modal === 'lake' && modalLast === 'lake' && d.open) return;
      if (ui.modal !== 'lake') leaveLake();
      if (!ui.modal) {
        if (d.open) d.close();
        delete inner.dataset.scene;
        modalLast = '';
        return;
      }
      let y = ui.scrollSheet || ui.modal !== modalLast ? 0 : inner.scrollTop;
      ui.scrollSheet = false;
      const [title, body] = sheetMap[ui.modal](ui.form);
      const closeLabel =
        ui.modal === 'simRemote'
          ? 'Done'
          : ['alarm', 'memory', 'phase', 'timer', 'replace', 'setNight', 'slotWrite', 'feedback'].includes(ui.modal)
            ? 'Cancel'
            : 'Close';
      panelHTML(
        inner,
        '<div class="navrow"><h1 id="mtitle">' +
          title +
          '</h1>' +
          btn('close', closeLabel, 'tiny') +
          '</div><div class="stack">' +
          viewClockHint() +
          (ui.sheetAlert ? note(esc(ui.sheetAlert), '', 'warn') : '') +
          body +
          '</div>',
        'sheet-' + ui.modal
      );
      if (!d.open) d.showModal();
      if (ui.modal === 'lake') mountLake();
      inner.scrollTop = ui.sheetAlert ? 0 : y;
      modalLast = ui.modal;
    }
    function showStorageState() {
      if (trial || !by('view')) return;
      const old = by('localStatus');
      if (canSave) {
        old?.remove();
        return;
      }
      const panel = old || document.createElement('div');
      panel.id = 'localStatus';
      panel.setAttribute('role', 'status');
      const kind = nightConflict ? 'conflict' : 'local';
      if (panel.dataset.kind === kind) return;
      panel.dataset.kind = kind;
      panel.innerHTML = nightConflict
        ? note(
            'Night changed in another tab',
            'This tab is temporary. Your newer saved night is protected.' +
              btn('savedNight', 'Open saved night', 'soft full'),
            'warn'
          )
        : note(
            'Temporary demo',
            'Browser storage is unavailable. Save any copy you want to keep before leaving.',
            'warn'
          );
      if (!old) by('view').prepend(panel);
    }
    function render() {
      if (ui.page !== 'bedside') exitBedside();
      const toast = by('toast');
      if (toast.dataset.page && toast.dataset.page !== ui.page) {
        toast.textContent = '';
        delete toast.dataset.page;
      }
      if (s.quietPlan && !sameNight(s.quietPlan)) s.quietPlan = null;
      if (s.draftReview && !sameNight(s.draftReview)) s.draftReview = null;
      let view = by('view'),
        pos = ui.scrollPage ?? view.scrollTop;
      ui.scrollPage = null;
      const activeEl = document.activeElement,
        focusKey = activeEl?.dataset?.field,
        activeBtn = activeEl?.dataset?.act;
      const opened = Array.from(document.querySelectorAll('details[open]')).map(
        e => e.querySelector('summary')?.textContent
      );
      applyTheme();
      refreshHeader();
      const mainMarkup = screenMap[ui.page]();
      if (
        [
          'tonight',
          'remote',
          'profiles',
          'settings',
          'widgets',
          'nap',
          'auto',
          'ticket',
          'history',
          'sleep',
          'week',
          'recap',
          'appearance',
          'lakeGallery',
        ].includes(ui.page)
      )
        panelHTML(view, mainMarkup, ui.page + '-' + (trial?.phone || ''));
      else {
        delete view.dataset.scene;
        view.innerHTML = mainMarkup;
      }
      panelHTML(
        by('tabs'),
        tabs
          .map(([k, i, n]) =>
            btn(
              'tab:' + k,
              '<span><i class="tabInk" aria-hidden="true"></i>' + icon(i) + '</span>' + n,
              '',
              k === ui.tab ? 'aria-current="page"' : ''
            )
          )
          .join(''),
        'navigation'
      );
      by('layout').hidden = false;
      by('fallback').hidden = true;
      by('phone').style.setProperty('--head', by('header').offsetHeight + 'px');
      if (ui.page === 'lakeGallery') paintLakeGallery(view);
      drawRails();
      drawModal();
      document.querySelectorAll('details').forEach(e => {
        if (opened.includes(e.querySelector('summary')?.textContent)) e.open = true;
      });
      view.scrollTop = pos;
      if (ui.page === 'tonight' && !ui.modal) focusStep();
      if (['ticket', 'nap'].includes(ui.page) && !ui.modal) focusNapBar();
      if ((focusKey || activeBtn) && !view.contains(document.activeElement)) {
        const target = Array.from(
          document.querySelectorAll(
            ui.modal
              ? '#modal [data-field],#modal [data-act]'
              : '#view [data-field],#view [data-act],#tabs button,#header button'
          )
        ).find(x => (focusKey ? x.dataset.field === focusKey : x.dataset.act === activeBtn));
        if (target && !target.disabled && target.type !== 'text' && target.type !== 'time')
          target.focus({
            preventScroll: true,
          });
      }
      pin();
      restoreControl();
      finishPaint();
      persist();
      showStorageState();
      completeSave();
      syncBedsideIdle();
      document.title = 'Nocturne · ' + tabs.find(x => x[0] === ui.tab)[2];
    }
    // === Tonight ===
    function graph(p) {
      const xs = p.stages,
        live = p === s.run && reporting() && !s.run.temp ? active()?.index : -1;
      if (!xs.length) return note('No steps to show');
      const viewWidth = by('view')?.clientWidth || Math.min(innerWidth, 490);
      const wide = s.durationWidth,
        small =
          xs.length > 6 ||
          viewWidth < 350 ||
          viewWidth / parseFloat(getComputedStyle(document.documentElement).fontSize) < 21;
      const simple = wide || small;
      const bar = (x, i) => {
        const text = hm(x.at) + '–' + hm(x.until) + ' · ' + level(x),
          n = 'Step ' + (i + 1) + ' · ' + text;
        let cls = 'bar ' + x.mode + (live === i ? ' live' : '');
        let content =
          (!simple ? '<span class="bar-time">' + hm(x.at) + '</span>' : '') +
          `<span class="bay"><i style="--height:${x.f}%"></i>${live === i ? '<em>' + (i + 1) + '</em>' : ''}</span>` +
          (!simple
            ? '<span class="name">' +
              niceMode(x) +
              '</span><b>' +
              temp(x.t) +
              '</b><span class="eff">' +
              x.f +
              '%</span>'
            : '');
        let attr = `aria-label="${n}" style="--n:${wide ? x.d : 1}"`;
        return `<span class="${cls}" ${attr}>${content}</span>`;
      };
      const plot = '<span class="bars ' + (simple ? 'dur' : '') + '">' + xs.map(bar).join('') + '</span>';
      return (
        plot +
        (simple
          ? '<small>' + xs.map((x, i) => i + 1 + ' ' + niceMode(x) + ' ' + x.f + '%').join(' · ') + '</small>'
          : '')
      );
    }
    function connectBanner() {
      if (online()) return '';
      return card(
        s.link === 'released' ? 'Released for another phone' : 'BedJet disconnected',
        info('Last seen ' + hm(device().seen ?? s.now) + '. Current mode unknown. Drafts stay on this device.') +
          btn('connect', s.link === 'released' ? 'Take back control' : 'Reconnect', 'soft full')
      );
    }
    function tonight() {
      const p = plan(),
        nap = napPlan(),
        r = s.run,
        ended = recentNight();
      let body = '';
      if (!r && s.manual)
        body =
          '<section class="hero" id="stopzone"><h2>' +
          (!online() ? 'Last reported' : names[s.manual.mode] + ' running') +
          '</h2>' +
          info(
            online()
              ? level(s.manual) + ' · ' + (s.manual.verified ? 'Off at ' + hm(s.manual.end) : 'Timer unverified')
              : 'Reconnect to check the current mode.'
          ) +
          btns(btn('off', 'Turn BedJet off', 'dangerfill', offIf(!online())), btn('tab:remote', 'Remote', 'ghost')) +
          '</section>';
      else body = ended ? morningView(ended) : steadyHeader(p) + programme(p);
      body += connectBanner();
      if (!r && !s.manual) body += endNotice();
      if (!s.manual && !ended) body += heldWakeCard(p);
      if (s.manual) body += btn('startNight', 'Start night instead', 'outline full', offIf(!online()));
      if (!r && !s.manual && !ended && p.needsWake)
        body += note('Confirm your wake time', 'No eligible alarm. Check ' + hm(p.wake) + ' before starting.', 'warn');
      if (!r && !s.manual && canAskAlarm())
        body += card(
          'Unnamed alarm · ' + hm(s.alarm),
          info('Use this alarm for tonight only?') +
            btns(btn('acceptUnknown', 'Use ' + hm(s.alarm), 'soft'), btn('dismissUnknown', 'Ignore', 'ghost'))
        );
      if (s.wakePrompt) body += wakeCard();
      if (!hasConfirmedNight() && (s.reminded || s.startPrompt)) body += reminderCards();
      if (!r && !ended && s.recap)
        body += jump('checkin', 'sun', 'How did you sleep?', 'Review your night and give feedback.', 'scenic');
      if (!r && s.resume) body += resumeCard();
      if (!ended) body += nightUtilities(p);
      body += napRow(p, nap);
      if (s.ticket || (s.ticketNote && r?.type !== 'nap'))
        body += jump('page:ticket', 'alarm', 'Scheduled nap', ticketName());
      if (s.auto.enabled && !r) body += autoSummary();
      if (s.status && !r && !ended) body += alerts();
      body +=
        jump(
          'page:history',
          'moon',
          'Night history',
          s.records.length
            ? esc(s.records[0].name) + ' · ' + duration(s.records[0].elapsed) + ' of use'
            : s.health
              ? 'Last night · 6 h 43 min asleep'
              : 'Programme history',
          'scenic'
        ) +
        recapPreview() +
        '<div class="demoLinks">' +
        (trial ? btn('returnTrial', 'My night', 'tiny', 'aria-label="Leave demo and return to my night"') : '') +
        '</div>';
      return body;
    }
    function setNight(f) {
      const p = findProfile(f.id),
        override = f.kind === 'fixed',
        rule = wakeRule(p, s.now, f.narrow ? [f.low, f.high] : null),
        alarm = f.kind === 'alarm' && wakeAccepted(s.alarm, s.now, rule);
      let t = override ? f.until : alarm ? tod(s.alarm + alignmentFor(s.now, s.alarm, s.alarmSource)) : rule.usual;
      const test = prepareNight(p, s.now, nextAt(s.now, t), p.id === chosen().id ? s.edits : {}, pendingLimit(p));
      if (f.narrow && f.low >= f.high) test.error = 'The earliest time must come before the latest.';
      return [
        'Set tonight',
        select('f.id', 'Profile', f.id, profOpts()) +
          select('f.kind', 'Wake from', f.kind, [
            ['alarm', 'Phone alarm'],
            ['usual', 'Usual wake'],
            ['fixed', 'Set time'],
          ]) +
          (override
            ? timeField('f.until', 'Wake at', f.until)
            : f.kind === 'alarm'
              ? info(
                  alarm
                    ? 'Eligible alarm · ' + exactPhoneTime() + (t !== s.alarm ? ' · Later return ' + hm(t) : '')
                    : 'No eligible alarm. ' + (rule.guarded ? 'Confirm ' : 'Using ') + hm(rule.usual) + '.'
                )
              : '') +
          (rule.global
            ? info('Wake protection locks the wake time after starting.')
            : toggle('f.lock', 'Lock wake after starting', f.lock, 'Ignore changes to the alarm during this night.')) +
          toggle('f.narrow', 'Limit alarms for tonight', f.narrow) +
          (f.narrow ? timeField('f.low', 'Earliest', f.low) + timeField('f.high', 'Latest', f.high) : '') +
          (test.error
            ? note('Review the timing', test.error, 'warn') + alternativeTimes(f, p, test)
            : stats(['Wake', hm(test.wake)], ['Planned Off', hm(test.end)])) +
          (f.suggested && !test.error ? info('Preview only · tap Use tonight to confirm.') : '') +
          (f.id !== chosen().id && Object.keys(s.edits).length
            ? note('Changing the profile clears tonight’s step edits.', '', 'warn')
            : '') +
          btn('saveNight', 'Use tonight', 'solid full', offIf(!!test.error)) +
          btn('clearNight', 'Use weekly settings', 'ghost full'),
      ];
    }
    fields.napMode = k => {
      ui.nap.fillMode = k;
      ui.nap.fillT = clamp(ui.nap.fillT, ...temps[k]);
    };
    Object.assign(screenMap, {
      tonight,
      nap: napEditor,
    });
    Object.assign(sheetMap, {
      setNight,
      alarm: sampleAlarm,
      stopTracking: () => [
        'Stop tracking?',
        note(
          'The BedJet may keep running.',
          'No Off command will be sent. The app stops updating this night until you track it again.',
          'warn'
        ) +
          btn('stopTrackingYes', 'Stop tracking only', 'danger full') +
          btn('close', 'Keep tracking', 'ghost full'),
      ],
    });
    Object.assign(handlers, {
      startNight() {
        const p = draftPlan();
        if (p.needsWake)
          return show('confirmWake', {
            until: tod(p.wake),
          });
        requestSequence(p);
      },
      startNap() {
        requestSequence(napPlan());
      },
      napEdit: startEditingNap,
      saveNap: saveNapDraft,
      setNight() {
        show('setNight', {
          id: chosen().id,
          kind: s.wakeChoice ?? (s.wakeOverride == null ? (chosen().alarm || s.guardOn ? 'alarm' : 'usual') : 'fixed'),
          until: tod(draftPlan().wake),
          lock: s.locked ?? chosen().protect,
          narrow: !!s.window,
          low: s.window?.[0] ?? 390,
          high: s.window?.[1] ?? 450,
        });
      },
      saveNight() {
        let f = ui.form,
          p = findProfile(f.id);
        if (chosen().id !== p.id) s.edits = {};
        s.profileId = p.id;
        s.locked = f.lock;
        s.wakeChoice = f.kind;
        s.wakeOverride = f.kind === 'fixed' ? f.until : f.kind === 'usual' ? wakeRule(p).usual : null;
        s.window = f.narrow ? [f.low, f.high] : null;
        closeSheet();
        tip('Updated for tonight');
      },
      clearNight() {
        delete s.alignedAt;
        s.quietPlan = null;
        s.draftReview = null;
        s.edits = {};
        s.profileId = null;
        s.window = null;
        s.locked = null;
        s.wakeOverride = null;
        s.wakeChoice = null;
        closeSheet();
        tip('Weekly plan restored');
      },
      useProfile(id) {
        if (chosen().id !== id) s.edits = {};
        s.profileId = id;
        goTab('tonight');
        tip('Selected for tonight only');
      },
      alarmSheet() {
        show('alarm', {
          enabled: s.alarm != null,
          time: s.alarm ?? 420,
          source: s.alarmSource,
          seconds: s.alarmSeconds || 0,
          align: !!alignmentFor(s.run?.start ?? s.now, s.alarm, s.alarmSource),
        });
      },
      saveAlarm() {
        const f = ui.form;
        const q = alarmProposal(f);
        if (q.block) return showError(q.block);
        s.ignoredAlarm = null;
        saveTimeLabels();
        const msg = moveAlarm(f.enabled ? f.time : null, f.source, q.seconds, q.shift);
        closeSheet();
        if (ui.page === 'tonight' && !s.manual && plan().type === 'night') {
          if (!s.run && recentNight()) handlers.nextNight();
          if (currentReview(plan())) return;
        }
        tip(msg);
      },
      details() {
        ui.detail = !ui.detail;
      },
      boundary() {
        stepClock(1);
        if (!s.run) closeSheet();
      },
      stopTracking() {
        show('stopTracking');
      },
      stopTrackingYes() {
        s.run.untracked = true;
        closeSheet();
        tip('Tracking stopped · BedJet still running');
      },
      trackAgain() {
        s.run.untracked = false;
        tip('Tracking resumed');
      },
      resume() {
        if (!showError(resumeNight())) tip('Resumed with your stage edits');
      },
      dismissResume() {
        s.resume = null;
      },
      dismissReminder() {
        s.reminded = false;
      },
    });
    // === Remote ===
    const timerOpts = [1, 5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 240, 360, 480, 600, 719];
    const testsTimer = [
      ['ok', 'Fresh report'],
      ['none', 'No report'],
      ['extra', 'Two extra minutes'],
      ['old', 'Matching but old'],
      ['old60', 'Old 60 min'],
      ['short', 'Three minutes short'],
      ['stale', 'Other session'],
      ['count', '12 s later'],
    ];
    const testsRamp = [
      ['ok', 'Full ramp'],
      ['interrupt', 'Stop at 55%'],
      ['jump', 'Timer jumps'],
    ];
    function timerSettings() {
      return (
        select('s.sim.timer', 'Timer report', s.sim.timer, testsTimer) +
        select('s.sim.ramp', 'Cool fan ramp', s.sim.ramp, testsRamp) +
        select('s.sim.off', 'After Off', s.sim.off, [
          ['normal', 'Normal delay'],
          ['hold', 'Hold queue'],
        ]) +
        info('Test conditions affect the next manual action. No commands leave this preview.') +
        btn('normalReports', 'Use normal reports', 'tiny full')
      );
    }
    function modeTiles() {
      const live = reporting() ? actual() : null;
      return (
        '<div class="triple modeGrid">' +
        modes
          .map(k => {
            const sel = k !== 'off' && k === live?.mode,
              remember = rememberedFields(device(), k).includes('d'),
              cap = k === 'off' || (k === 'cool' && live?.mode !== 'cool') ? '' : 'max ' + temp(temps[k][1]);
            return btn(
              k === 'off' ? 'off' : 'mode:' + k,
              icon(k) +
                '<span>' +
                names[k] +
                info(
                  k !== 'off' && recallLimits(device().memory[k])
                    ? 'Review timer'
                    : remember
                      ? duration(device().memory[k].d)
                      : cap
                ) +
                '</span>',
              'tile ' + k + (sel ? ' chosen' : ''),
              'aria-pressed="' + sel + '" ' + offIf(!online())
            );
          })
          .join('') +
        btn('boost', icon('ramp') + 'Boost', 'tile short', offIf(!online() || queue)) +
        btn(
          s.run ? 'tab:tonight' : 'timer',
          icon('alarm') +
            (s.run
              ? 'View programme'
              : s.manual
                ? 'Timer · ' + (s.manual.verified ? shortDuration(s.manual.end - s.now) : 'Check')
                : 'Timer · ' + shortDuration(device().draft.d)),
          'tile short wide',
          offIf(!!queue || !online() || s.manual?.mode === 'turbo')
        ) +
        '</div>'
      );
    }
    function queueView() {
      if (!queue) return '';
      const x = queue.intent;
      return card(
        x ? 'Off, then ' + names[x.mode] : 'Turning off…',
        info(
          x
            ? 'The follow-up requires fresh standby within two seconds.'
            : 'Tap a mode while Off is finishing to try a follow-up. Off alone cannot start another mode.'
        ) +
          (s.sim.off === 'hold'
            ? x
              ? '<div class="stack"><p>Choose the simulated wait after your tap.</p>' +
                btns(btn('queueAt:1999', '1,999 ms', 'solid'), btn('queueAt:2000', '2,000 ms')) +
                btns(btn('queueSwap', 'New connection'), btn('queueActive', 'Programme starts')) +
                '</div>'
              : btn('queueAt:0', 'Finish Off', 'soft full')
            : '') +
          (x ? btn('discard', 'Cancel follow-up', 'ghost full') : '')
      );
    }
    function manualView() {
      const m = s.manual,
        live = !!m,
        x = m || device().draft,
        k = x.mode,
        limit = maxTime(k, x.t, x.f);
      const blocked = live && (!online() || !x.verified),
        ramping = live && changingFan?.m === m,
        target = ramping ? changingFan.target : x.f;
      const inlineRamp = ramping && !blocked && true;
      const till = m ? m.end - s.now : x.d;
      const heatInfo = live && k === 'heat' && !blocked ? heatHeadroom(m, till) : null;
      return (
        '<div class="remoteControls" data-stable="manual">' +
        card(
          live ? names[k] + ' settings' : 'Cool draft',
          (m && !m.verified && online()
            ? info(
                m.unlinked
                  ? 'New connection · check the time remaining' + (k === 'turbo' ? '.' : ' or set a new timer.')
                  : ''
              ) + btn('freshRead', 'Read timer again', 'soft full')
            : '') +
            (k === 'turbo'
              ? lockedTrack('Turbo temperature', temp(43), k, 'Fixed for 10 minutes')
              : reportedTrack(x, k, blocked, heatInfo?.t)) +
            range(
              'manual.f',
              ramping ? 'Fan target' : 'Fan speed',
              target,
              5,
              100,
              5,
              '%',
              k,
              blocked,
              0,
              '',
              heatInfo?.f
            ) +
            releaseReceipt() +
            (ramping && !inlineRamp
              ? info('Current fan · ' + m.f + '% · Changing gradually to ' + target + '%') +
                btn('stopFanChange', 'Keep current speed', 'outline full')
              : '') +
            (k === 'turbo'
              ? metric('Turbo countdown', m?.verified && online() ? duration(till) : 'Unverified')
              : live && (!online() || !m.verified)
                ? metric('Requested timer', duration(m.d))
                : selectTime(
                    'manual.d',
                    live ? 'Run time left' : 'Duration',
                    till,
                    timerOpts.filter(v => v <= limit)
                  )) +
            (live && m.verified && online() ? metric('Off stays at', dh(m.end)) : '') +
            (live && m.mode === 'cool' && m.verified && online()
              ? btn('liveCompare', 'Compare with Cool draft', 'ghost full')
              : '') +
            (live && online() && !m.verified && k !== 'turbo' ? btn('timer', 'Set a new timer', 'outline full') : ''),
          live
            ? online() && m.verified
              ? inlineRamp
                ? btn(
                    'stopFanChange',
                    'Keep ' + m.f + '%',
                    'tiny rampKeep',
                    'aria-label="Keep current speed, ' + m.f + '%"'
                  )
                : memoryChoice(m)
              : ''
            : btn('coolDraft', 'Start Cool', 'solid', offIf(!online()))
        ) +
        '</div>'
      );
    }
    function remote() {
      const x = actual(),
        r = s.run,
        m = s.manual;
      const title = !online()
        ? 'Mode unknown'
        : r && !reporting()
          ? 'Waiting for report'
          : queue
            ? 'Stopping…'
            : x
              ? smallOutput(x)
              : 'BedJet off';
      const detail = queue
        ? queue.intent
          ? 'Waiting to start ' + names[queue.intent.mode]
          : 'Waiting for standby'
        : !online()
          ? 'Last seen ' + hm(device().seen ?? s.now)
          : r
            ? r.untracked
              ? 'Tracking stopped'
              : r.temp
                ? 'Resume at ' + hm(r.temp.until)
                : esc(r.name) + ' · Step ' + (active()?.index + 1)
            : m
              ? m.verified
                ? shortDuration(m.end - s.now) + ' left · Off ' + hm(m.end)
                : 'Timer unverified'
              : 'Ready';
      return (
        '<div id="stopzone" class="stack"><section class="hero remoteHero"><div class="headrow">' +
        btn('compareDevices', icon('bt') + esc(device().name), 'roomLabel', 'aria-label="Compare BedJet rooms"') +
        '</div><div><h1>' +
        title +
        '</h1>' +
        info(detail) +
        '</div></section>' +
        modeTiles() +
        '</div>' +
        connectBanner() +
        (queue
          ? queueView()
          : !online()
            ? ''
            : m && !m.verified && s.status
              ? note(esc(s.status.head), esc(s.status.detail), 'warn')
              : s.status?.tone === 'warn' || r
                ? alerts()
                : '') +
        (r
          ? card(
              'Programme',
              info(
                r.untracked
                  ? 'The app has stopped tracking.'
                  : !online()
                    ? 'Last confirmed plan · ' + esc(r.name)
                    : 'Planned Off · ' + dh(r.end)
              ) +
                btns(
                  btn('tab:tonight', 'View stages', 'soft'),
                  btn(
                    'adjust',
                    r.type === 'night' ? 'Override or replace' : 'Replace ' + r.type,
                    'outline',
                    offIf(!online() || r.untracked)
                  )
                )
            )
          : queue
            ? ''
            : manualView()) +
        btn('bedside', icon('moon') + 'Bedside view', 'outline full') +
        heading('Saved presets', btn('page:presets', 'Manage', 'tiny')) +
        (s.presets.length
          ? '<div class="presetGrid">' +
            s.presets
              .map(
                (p, i) =>
                  '<div class="split">' +
                  btn(
                    'presetStart:' + i,
                    '<div>' + esc(p.name) + info(duration(sum(p.steps, x => x.d))) + '</div>',
                    'outline grow',
                    'data-hold="presetEdit:' + i + '" ' + offIf(!online() || queue)
                  ) +
                  ib('presetEdit:' + i, 'edit', 'Edit ' + esc(p.name)) +
                  '</div>'
              )
              .join('') +
            '</div>'
          : '') +
        btn('presetEdit:new', 'New preset', 'outline full') +
        jump('settingsMode:cool', 'edit', 'Remembered modes', 'Change what the mode tiles recall') +
        jump('simRemote', 'remote', 'Test the connection', 'Try a delayed Off or an early timer reading') +
        jump('activity', 'list', 'Command log', esc(s.log[0]?.message || 'No actions yet'))
      );
    }
    function askMode(x, from = 'Remote') {
      if (!online()) return tip('Reconnect to send a new command.');
      if (queue) {
        follow(x);
        return;
      }
      if (s.run) {
        show('replace', {
          x: copy(x),
          from,
          d: Math.min(10, Math.max(1, s.run.end - s.now - 1)),
          kind: s.run.type === 'night' ? 'temp' : 'end',
          owner: s.run.id,
          session: s.session,
          revision: s.revision,
          at: s.now,
        });
        return;
      }
      if (!showError(startMode(copy(x), from))) {
        ui.scrollPage = 0;
        closeSheet();
      }
    }
    function requestSequence(plan) {
      if (showError(plan.error)) return;
      if (!online() || queue) return showError('Wait for a confirmed BedJet connection.');
      if (s.run || s.manual) {
        show('sequence', {
          plan,
          owner: s.run?.id,
          manual: s.manual?.end,
          session: s.session,
        });
        return;
      }
      if (!showError(begin(plan)))
        if (ui.page === 'tonight') {
          if (plan.type === 'night') ui.startedHere = s.run.id;
          closeSheet();
          ui.mini = null;
        } else goTab('tonight');
    }
    function replaceView(f) {
      let r = s.run;
      if (!r || r.id !== f.owner) return ['Programme changed', note('Choose the action again.')];
      const limit = null,
        allow = r.type === 'night',
        temporary = f.kind === 'temp';
      const x = f.x,
        m = names[x.mode],
        ceiling = temporary ? Math.min(limit || 100, r.profile?.max || 100) : 100;
      const floor = temporary ? r.profile?.min || 5 : 5;
      x.f = clamp(x.f, floor, ceiling);
      const options = temporaryOptions(r, x, f.d),
        { high: max, low: minimum, d: dur, why, next: dest } = options;
      const outside = temporary && (x.t < r.profile.tmin || x.t > r.profile.tmax);
      if (temporary && why)
        return [
          'Keep ' + esc(r.name),
          note('No temporary return available', why, 'warn') +
            note('Your programme is unchanged', 'Wake ' + hm(r.wake) + ' · Off ' + hm(r.end) + '.') +
            btn('close', 'Keep current programme', 'solid full') +
            btn('pick:f.kind:end', 'Review a replacement instead', 'ghost full', offIf(!reporting())),
        ];
      return [
        (allow ? 'Adjust ' : 'Replace ') + esc(r.name),
        (allow
          ? choose('f.kind', f.kind, [
              ['temp', 'Then resume'],
              ['end', 'Replace night'],
            ])
          : '') +
          quickComfort(r, f) +
          select('tempMode', 'Mode', x.mode, modeOpts(false)) +
          (x.mode === 'turbo'
            ? metric('Fixed temperature', temp(43))
            : range('f.x.t', 'Temperature', x.t, ...temps[x.mode], 0.5, 'temp', x.mode)) +
          range('f.x.f', 'Fan speed', x.f, floor, ceiling, 5, '%', x.mode) +
          (f.kind === 'temp'
            ? range('f.d', 'Duration', dur, minimum, max, 1, 'min') +
              (max < 60 ? info('Up to ' + duration(max) + ' fits before Wake-up at ' + hm(wakeStart(r)) + '.') : '') +
              (outside
                ? note(
                    'Outside the profile limits',
                    'Choose a temperature between ' + temp(r.profile.tmin) + ' and ' + temp(r.profile.tmax) + '.',
                    'warn'
                  )
                : note(
                    'Resume at ' + hm(s.now + dur),
                    (dest ? level(dest) : 'Programme') + ' · Wake stays at ' + hm(r.wake) + '.',
                    'ok'
                  )) +
              silentWarning(r, dur) +
              btn(
                'replaceConfirm',
                m + ' for ' + duration(dur) + ', then resume',
                'solid full',
                offIf(!reporting() || outside)
              )
            : selectTime(
                'f.x.d',
                'Duration',
                x.d,
                timerOpts.filter(v => v <= maxTime(x.mode, x.t, x.f))
              ) +
              note('End this programme?', m + ' replaces the remaining stages. There is no automatic return.', 'warn') +
              btn(
                'replaceConfirm',
                'End ' + (r.type === 'night' ? 'night' : r.type) + ' and start ' + m,
                'dangerfill full',
                offIf(!online())
              )) +
          btn('close', 'Keep current programme', 'ghost full'),
      ];
    }
    function timerView(f) {
      const x = s.manual || device().draft,
        limit = maxTime(x.mode, x.t, x.f),
        n = f.kind === 'at' ? nextAt(s.now, f.until) - s.now : f.d;
      return [
        s.manual ? 'Current timer' : 'Cool timer',
        choose('f.kind', f.kind, [
          ['minutes', 'Duration'],
          ['at', 'Finish at'],
        ]) +
          (f.kind === 'at'
            ? timeField('f.until', 'Off at', f.until)
            : range('f.d', 'Minutes', f.d, 1, limit, 1, 'min') +
              choose(
                'f.d',
                f.d,
                [...[5, 15, 30, 60, 90].filter(x => x < limit).map(x => [x, x + 'm']), [limit, 'Max']],
                'chips'
              )) +
          timerExtras(f, x, n, limit) +
          (f.lose ? info('No receipt will arrive for this sample adjustment.') : '') +
          (n <= limit
            ? stats(['Duration', duration(n)], ['Off', dh(s.now + n)])
            : note('Too long', 'Maximum for this setting is ' + duration(limit) + '.', 'warn')) +
          btn(
            'timerSave',
            s.manual ? 'Set timer' : 'Update draft',
            'solid full',
            offIf(n > limit || (!!s.manual && !online()))
          ),
      ];
    }
    function settingsMode(f) {
      const x = f.x,
        cap = maxTime(x.mode, x.t, x.f);
      return [
        'Remembered modes',
        select('memoryType', 'Tile', x.mode, modeOpts(false)) +
          (x.mode === 'turbo'
            ? metric('Fixed temperature', temp(43))
            : range('f.x.t', 'Temperature', x.t, ...temps[x.mode], 0.5, 'temp', x.mode)) +
          range('f.x.f', 'Fan speed', x.f, 5, 100, 5, '%', x.mode) +
          (x.mode === 'turbo'
            ? metric('Remote timer', '10 min')
            : (x.d > cap
                ? note(
                    'Timer needs review',
                    'Saved ' + duration(x.d) + ' · maximum ' + duration(cap) + '. Choose a shorter time before saving.',
                    'warn'
                  )
                : '') +
              range('f.x.d', 'Run time', x.d, 1, cap, 1, 'min') +
              durationInput('f.x.d', x.d, cap)) +
          btn('saveMemory', 'Save ' + names[x.mode] + ' tile', 'solid full', offIf(x.d > cap)) +
          info('These values belong to ' + esc(device().name) + '. Your separate Cool draft stays unchanged.') +
          btn('forgetMode', 'Use quick default', 'ghost full'),
      ];
    }
    function presets() {
      return (
        top('Saved presets', btn('presetEdit:new', 'New', 'tiny')) +
        card(
          'Quick modes',
          info('Use a preset immediately or change the saved settings.') +
            modes
              .slice(0, 5)
              .map(
                m =>
                  '<div class="split">' +
                  jump(
                    'quick:' + m,
                    m,
                    names[m] + info(quickSourceLabel(m)),
                    temp(s.quick[m].t) + ' · ' + s.quick[m].f + '% · ' + duration(s.quick[m].d)
                  ) +
                  ib('quickEdit:' + m, 'edit', 'Edit ' + names[m]) +
                  '</div>'
              )
              .join('')
        ) +
        jump('boostEdit', 'ramp', 'Boost', boostText(s.boost)) +
        pageTitle('Sequences') +
        s.presets
          .map((p, i) =>
            card(
              esc(p.name),
              strip(p.steps) +
                info(p.steps.map(x => niceMode(x) + ' ' + x.d + 'm').join(' · ')) +
                btns(
                  btn('presetStart:' + i, 'Start sequence', 'solid', offIf(!online())),
                  btn('presetEdit:' + i, 'Edit', 'outline')
                ) +
                btn('cloneSequence:' + i, icon('copy') + 'Duplicate', 'ghost full')
            )
          )
          .join('') +
        btn('presetEdit:new', 'Create sequence', 'outline full') +
        btn('turboExample', 'Try Turbo then cool', 'ghost full')
      );
    }
    function presetEditor() {
      let p = ui.preset;
      return (
        top('Edit sequence', btn('savePreset', 'Save', 'tiny', offIf(!!presetPlan(p).error))) +
        card(
          '',
          textField('ui.preset.name', 'Name', p.name) +
            strip(p.steps) +
            info(duration(sum(p.steps, x => x.d)) + ' · ' + p.steps.length + ' steps')
        ) +
        sequenceAdvice(p) +
        card(
          'Steps',
          phaseRows('steps', p.steps) + btn('phase:steps:new', 'Add step', 'soft full', offIf(p.steps.length >= 32))
        ) +
        (ui.presetIndex >= 0 ? btn('deletePreset', 'Delete this preset', 'danger full') : '')
      );
    }
    function reportSheet() {
      let live = online(),
        x = actual();
      return [
        'Device report',
        card(
          esc(device().name),
          metric('Connection', live ? 'Connected' : s.link === 'released' ? 'Released' : 'Lost') +
            metric('Last reading', dh(live ? s.now : (device().seen ?? s.now))) +
            metric('Current mode', live && (!s.run || reporting()) ? level(x) : 'Unknown') +
            (live && s.manual
              ? metric('Timer', s.manual.verified ? 'Confirmed · ' + hm(s.manual.end) : 'Unverified')
              : '') +
            (s.run ? metric('Programme', esc(s.run.name)) + metric('Timer difference', s.offset + ' s') : '')
        ) +
          btns(
            live ? btn('disconnect', 'Lose signal', 'outline') : btn('connect', 'Reconnect', 'solid'),
            btn('off', 'Off', 'danger', offIf(!live))
          ) +
          jump('page:device', 'bt', 'Your BedJet', 'Select a simulated unit or release control') +
          jump('activity', 'list', 'Command log', 'Review this session') +
          jump('supportNote', 'share', 'Support summary', 'Preview a short copy without identifiers') +
          info('All values are simulated. The preview cannot connect to a real BedJet.'),
      ];
    }
    Object.assign(screenMap, {
      remote,
      presets,
      presetEditor,
    });
    Object.assign(sheetMap, {
      replace: replaceView,
      timer: timerView,
      memory: settingsMode,
      report: reportSheet,
      simRemote: () => [
        'Test Remote',
        timerSettings() +
          btn('close', 'Return to controls', 'solid full') +
          info(
            'To test a follow-up, hold the queue, tap Off, then tap Heat. Choose the elapsed time once both requests are visible.'
          ),
      ],
      off: () => [
        'Turn the BedJet off?',
        note(
          s.run ? 'End ' + esc(s.run.name) + ' and stop airflow.' : 'Stop airflow.',
          eligibleResume(s.run) && s.now < s.run.wake
            ? 'Resume is available before ' +
                hm(Math.min(s.now + 15, s.run.wake)) +
                '. A started Turbo step won’t repeat.'
            : 'The current programme ends without a return.',
          'warn'
        ) +
          btn('offYes', 'Turn BedJet off', 'dangerfill full') +
          btn('close', 'Keep running', 'ghost full'),
      ],
      sequence: sequenceView,
      activity: () => [
        'Command log',
        info('Most recent first · simulated events only') +
          (s.log.map(e => metric(hm(e.t), esc(e.message))).join('') || note('No commands yet.')),
      ],
      deletePreset: () => [
        'Delete this preset?',
        info('Only the simulated preset will be removed.') + btn('deletePresetYes', 'Delete preset', 'danger full'),
      ],
    });
    Object.assign(handlers, {
      report() {
        show('report');
      },
      simRemote() {
        show('simRemote');
      },
      activity() {
        show('activity');
      },
      mode(k) {
        reviewRemembered(k);
      },
      quick(k) {
        if (!s.run) goTab('remote');
        askMode(s.quick[k], 'Quick ' + names[k]);
      },
      coolDraft() {
        askMode(device().draft, 'Cool draft');
      },
      adjust() {
        askMode(device().memory.heat, 'Adjust programme');
      },
      boost() {
        show('boostDetails');
      },
      replaceConfirm() {
        const f = ui.form,
          r = s.run,
          x = copy(f.x);
        if (
          !r ||
          f.owner !== r.id ||
          f.session !== s.session ||
          f.revision !== s.revision ||
          f.at !== s.now ||
          !online()
        )
          return showError('The run changed. Check the current status.');
        if (f.kind === 'temp') {
          const { d, why } = temporaryOptions(r, x, f.d);
          if (
            showError(why) ||
            !tryTemporary(r, [
              {
                ...x,
                d,
                at: s.now,
                until: s.now + d,
              },
            ])
          )
            return;
          closeSheet();
          goTab('tonight');
        } else {
          if (x.d > maxTime(x.mode, x.t, x.f)) return showError('Shorten this mode before replacing the night.');
          stopRun(false, true);
          closeSheet();
          goTab('remote');
          showError(startMode(x, 'Replacement'));
        }
      },
      endTemp() {
        if (!reporting() || !s.run?.temp) return tip('Confirm the current programme first.');
        finishTemporary();
        tip('Original programme resumed');
      },
      off() {
        if (!online()) return tip('Reconnect first.');
        if (s.run) show('off');
        else {
          closeSheet();
          showError(requestOff());
          ui.scrollPage = 0;
        }
      },
      offYes() {
        closeSheet();
        showError(requestOff());
        ui.scrollPage = 0;
      },
      queueAt(n) {
        if (queue) releaseQueue(queue.tap == null ? performance.now() : queue.tap + Number(n));
      },
      discard() {
        if (queue) {
          queue.intent = null;
          releaseQueue();
          journal('Follow-up cancelled', 'Off kept priority. No further mode was sent.');
        }
      },
      queueSwap() {
        if (queue) {
          queue.intent = null;
          releaseQueue();
          s.session++;
          journal('No follow-up sent', 'Connection changed. Tap a mode again if needed.', 'warn');
        }
      },
      queueActive() {
        if (queue) {
          powerDown();
          queue.standby = true;
          queue.revision = s.revision;
          s.run = {
            ...draftPlan(),
            id: ++serial,
            untracked: true,
            revisions: [],
            events: [],
          };
          releaseQueue(queue.tap + 1999);
        }
      },
      freshRead() {
        freshRead();
      },
      connect() {
        if (!s.bluetooth || !s.nearby) return show('noBluetooth');
        if (!device().known) return handlers.pairUnit();
        connection('live');
        closeSheet();
        tip('Connected · no draft sent');
      },
      disconnect() {
        connection('lost');
        closeSheet();
      },
      release() {
        connection('released');
        closeSheet();
      },
      normalReports() {
        s.sim.timer = 'ok';
        s.sim.ramp = 'ok';
        s.sim.off = 'normal';
        if (queue) leaveRemote();
        ui.sheetAlert = '';
        tip('Normal reports restored');
      },
      settingsMode(k) {
        show('memory', {
          x: copy(device().memory[k]),
        });
      },
      saveMemory() {
        const x = ui.form.x;
        if (recallLimits(x)) return showError('Review the timer before saving.');
        writeMemory(device(), x);
        closeSheet();
        savedSetting('Saved to ' + names[x.mode] + ' tile', 'settingsMode:cool');
      },
      timer() {
        if (s.manual?.mode === 'turbo') return tip('The Turbo countdown is fixed.');
        let d = s.manual ? Math.max(1, s.manual.end - s.now) : device().draft.d;
        show('timer', {
          kind: 'minutes',
          d,
          until: tod(s.now + d),
          live: liveKey(),
        });
      },
      timerSave() {
        let f = ui.form,
          n = f.kind === 'at' ? nextAt(s.now, f.until) - s.now : f.d;
        if (ui.form.live !== liveKey()) return showError('The timer changed. Review the latest reading.');
        if (s.manual) {
          if (showError(changeTimer(n, 'Timer', f.kind === 'minutes', f.lose ? 'none' : s.sim.timer))) return;
        } else device().draft.d = n;
        closeSheet();
        tip(s.manual ? (s.manual.verified ? 'Timer confirmed' : 'Timer still unverified') : 'Cool draft updated');
      },
      presetEdit(i) {
        ui.presetIndex = i === 'new' ? -1 : +i;
        ui.preset =
          i === 'new'
            ? {
                name: 'My preset',
                steps: [],
              }
            : copy(s.presets[i]);
        changePage('presetEditor');
      },
      savePreset() {
        if (showError(presetPlan(ui.preset).error)) return;
        if (!ui.preset.name.trim()) return tip('Enter a name.');
        if (ui.presetIndex < 0) s.presets.push(copy(ui.preset));
        else s.presets[ui.presetIndex] = copy(ui.preset);
        backPage();
        savedSetting('Sequence saved', 'page:presets');
      },
      presetStart(i) {
        requestSequence(presetPlan(s.presets[i]));
      },
      deletePreset() {
        show('deletePreset');
      },
      deletePresetYes() {
        s.presets.splice(ui.presetIndex, 1);
        closeSheet();
        backPage();
      },
      sequenceYes() {
        const f = ui.form,
          p = f.plan;
        if (
          !online() ||
          queue ||
          s.run?.id !== f.owner ||
          s.manual?.end !== f.manual ||
          s.session !== f.session ||
          s.now !== p.start
        )
          return showError('The current state changed. Review before starting.');
        powerDown();
        closeSheet();
        requestSequence(p);
      },
    });
    fields.tempMode = k => {
      ui.form.x = copy(device().memory[k]);
      ui.form.d = Math.min(ui.form.d, maxTime(k, ui.form.x.t, ui.form.x.f));
    };
    fields.memoryType = k => (ui.form.x = copy(device().memory[k]));
    for (const k of ['t', 'f', 'd'])
      fields['manual.' + k] = v => {
        if (!s.manual) {
          device().draft[k] = v;
          return;
        }
        if (!online()) return tip('Reconnect first.');
        if (k === 'd') {
          showError(changeTimer(v, 'Timer'));
          return;
        }
        let m = s.manual;
        if (!m.verified) return;
        if (k === 't') {
          const range = reportedRange(m);
          if (!range || range[0] === range[1] || v < range[0] || v > range[1] || m.t < range[0] || m.t > range[1])
            return tip('Check the current range. Nothing sent.');
        }
        const option = liveAdjustment(m, k, v);
        if (!option.valid) {
          show('controlLimit', {
            ...option,
            live: liveKey(),
          });
          return;
        }
        if (v === m[k] && !changingFan) return;
        log(
          'One adjustment · ' +
            level({
              ...m,
              [k]: v,
            })
        );
        if (k === 'f' && sendFan(m, v, true)) {
          noteManualSend(m, k, v);
          return;
        }
        cancelFan();
        m[k] = v;
        rememberControl(m, k, v);
        noteManualSend(m, k, v);
        journal('Setting confirmed', level(m) + ' · Off ' + hm(m.end));
      };
    // === Profiles ===
    function impact(p) {
      const used = assigned(p.id),
        a = s.auto;
      const noteDays = used.length ? 'Used on ' + used.join(', ') + '.' : 'No weekly assignments.';
      return (
        noteDays +
        (a.profile === p.id
          ? ' Also selected for Auto-start' +
            (a.enabled
              ? ' · ' +
                (a.rule === 'fixed' ? hm(a.at) : duration(a.before) + ' before wake') +
                ' on ' +
                a.days.map(i => days[i].slice(0, 3)).join(', ')
              : ' (off)') +
            '.'
          : '')
      );
    }
    function reviseAssignments(change) {
      const before = chosen().id;
      change();
      if (before !== chosen().id && Object.keys(s.edits).length) {
        s.edits = {};
        journal(
          'Tonight’s profile changed',
          'Review the new stages. Edits to the previous profile were cleared.',
          'warn'
        );
      }
    }
    fields['s.fallback'] = id =>
      reviseAssignments(() => {
        s.fallback = id;
      });
    function cooldownOffer() {
      if (s.cooldownSeen) return '';
      ui.cooldown ??= Object.fromEntries(s.profiles.map(p => [p.id, !p.after.length]));
      return card(
        'Add a 10-minute Cooldown after waking?',
        info('For future nights · Cool at ' + temp(22) + ' and 30% fan. Replaces the selected after-wake steps.') +
          s.profiles
            .map(p =>
              toggle(
                'ui.cooldown.' + p.id,
                esc(p.name),
                !!ui.cooldown[p.id],
                p.after.length
                  ? 'Replaces ' + p.after.map(x => names[x.mode] + ' ' + duration(x.d)).join(', ')
                  : 'No after-wake steps'
              )
            )
            .join('') +
          btns(
            btn('offerCool', 'Add', 'solid', offIf(!s.profiles.some(p => ui.cooldown[p.id]))),
            btn('dismissCool', 'No thanks', 'ghost')
          )
      );
    }
    function homeProfiles() {
      const list = s.profiles.filter(p => !ui.onlyStars || p.star),
        tonight = s.run?.profile?.id || chosen().id;
      return (
        pageTitle('Profiles', btn('editor:new', '+ New', 'tiny')) +
        draftNotice() +
        '<div class="actions">' +
        btn('page:week', 'Weekly schedule', 'outline twice') +
        btn('page:restore', 'Import', 'ghost') +
        '</div>' +
        choose(
          's.durationWidth',
          s.durationWidth,
          [
            [false, 'Equal steps'],
            [true, 'By duration'],
          ],
          'seg mini'
        ) +
        '<div class="between">' +
        info('Drag the handle to reorder.') +
        btn(
          'pick:ui.onlyStars:' + !ui.onlyStars,
          ui.onlyStars ? 'All profiles' : 'Favourites',
          'tiny',
          'aria-pressed="' + !!ui.onlyStars + '"'
        ) +
        '</div>' +
        (list
          .map(p => {
            const q = compile(p, p.bed, nextAt(p.bed, p.usual)),
              active = tonight === p.id;
            const title =
              '<div class="row">' +
              ib('star:' + p.id, 'fav', p.star ? 'Remove favourite' : 'Add favourite').replace(
                'class="icon"',
                'class="icon ' + (p.star ? 'picked' : 'muted') + '"'
              ) +
              '<h2>' +
              esc(p.name) +
              '</h2></div>';
            return (
              '<section class="panel profileCard season-' +
              (p.season || 'none') +
              (active ? ' current' : '') +
              '" data-order="profiles" data-key="' +
              esc(p.id) +
              '"><div class="between">' +
              title +
              btn('pMenu:' + p.id, 'Manage', 'tiny', 'aria-label="Manage ' + esc(p.name) + '"') +
              '</div><div class="between">' +
              info(
                (active ? 'Tonight · ' : '') +
                  (s.fallback === p.id ? 'Default profile · ' : '') +
                  hm(p.bed) +
                  ' → ' +
                  hm(p.usual)
              ) +
              btn(
                'pMenu:' + p.id,
                '<span aria-hidden="true">⠿</span>',
                'handle',
                'data-handle aria-label="Move ' + esc(p.name) + '"'
              ) +
              '</div>' +
              graph(q) +
              info(esc(impact(p))) +
              (q.error ? note('Check this profile', q.error, 'warn') : '') +
              btns(
                btn('useProfile:' + p.id, 'Use tonight', 'outline', offIf(!!s.run)),
                btn('editor:' + p.id, 'Edit profile', 'ghost')
              ) +
              '</section>'
            );
          })
          .join('') || note('No favourites yet', 'Tap the star on a profile.')) +
        cooldownOffer() +
        jump(
          'page:auto',
          'alarm',
          'Auto-start',
          s.auto.enabled ? 'Enabled · ' + esc(findProfile(s.auto.profile)?.name) : 'Off · choose a wake rule'
        ) +
        jump('napEdit', 'moon', 'Quick nap', 'Set duration and optional airflow after wake') +
        jump('page:presets', 'remote', 'Saved presets', 'Build a timed sequence') +
        btn('restoreBuiltins', 'Restore built-in profiles', 'outline full')
      );
    }
    function week() {
      const i = ui.reviewDay,
        p = profileOn(i);
      return (
        top('Weekly schedule') +
        card(
          'Edit an evening',
          '<div class="week">' +
            days.map((d, k) => dayButton('weekday', d, k, i === k)).join('') +
            '</div>' +
            heading(days[i], '', 'Currently ' + esc(p.name)) +
            select('ui.weekPick', 'Profile', ui.weekPick ?? s.weekly[i], [
              ['', 'Default · ' + findProfile(s.fallback).name],
              ...profOpts(),
            ]) +
            btns(btn('assignWeek', 'Use on ' + days[i] + 's', 'solid'), btn('weekEdit', 'Edit profile', 'outline')) +
            note('Shared profile', esc(impact(findProfile(ui.weekPick ?? s.weekly[i]) || findProfile(s.fallback)))) +
            info('The starting evening determines the profile. Changing a day does not enable automatic starts.')
        ) +
        btn('copyWeek', 'Copy ' + days[i] + ' to other days', 'outline full') +
        weekUndoButton() +
        card(
          'All evenings',
          days
            .map((d, n) =>
              btn(
                'weekday:' + n,
                '<span>' +
                  d +
                  '</span><div class="tright grow">' +
                  esc(profileOn(n).name) +
                  (!s.weekly[n] ? info('Default') : '') +
                  '</div>' +
                  icon('chevron_next'),
                'item'
              )
            )
            .join('') + select('s.fallback', 'Default profile', s.fallback, profOpts())
        ) +
        jump(
          'page:auto',
          'alarm',
          'Auto-start',
          s.auto.enabled ? 'Separate automatic profile · ' + esc(findProfile(s.auto.profile)?.name) : 'Off'
        )
      );
    }
    function phaseRows(k, xs) {
      return xs
        .map(
          (x, i) =>
            '<div class="split">' +
            jump(
              'phase:' + k + ':' + i,
              x.mode === 'pause' ? 'moon' : x.mode,
              names[x.mode] + ' · ' + duration(x.d),
              x.mode === 'pause' ? 'Airflow off' : temp(x.t) + ' · ' + x.f + '%'
            ) +
            (xs.length > 1
              ? ib('up:' + k + ':' + i, i ? 'chevron_up' : 'chevron_down', i ? 'Move up' : 'Move down')
              : '') +
            '</div>'
        )
        .join('');
    }
    function phaseEditor(f) {
      const x = f.x,
        m = x.mode,
        profile = ui.page === 'editor' ? ui.editor : null;
      const timing = m === 'pause' && f.k === 'napSteps' && f.original ? f.original : x;
      const cap = maxTime(timing.mode, timing.t, timing.f);
      let min = profile?.min || 5,
        max = profile?.max || 100,
        lo = Math.max(temps[m][0], profile?.tmin || 0),
        hi = Math.min(temps[m][1], profile?.tmax || 43);
      const quick = f.k === 'steps',
        turboLock = (quick || f.k === 'napSteps') && m === 'turbo';
      if (quick) {
        lo = Math.ceil(lo);
        hi = Math.floor(hi);
      }
      const bad = m !== 'pause' && lo > hi;
      const issue = quick
        ? quickStepIssue(x)
        : turboLock && (x.f !== 100 || x.d > 10 || x.t !== 43)
          ? 'Use fixed Turbo settings.'
          : '';
      const fixed = turboLock && quick;
      return [
        f.i < 0 ? 'Add a step' : (phaseNames[f.k] || 'Edit') + ' · Step ' + (f.i + 1),
        (f.i < 0 && ui.page === 'editor'
          ? choose('f.k', f.k, [
              ['start', 'Start'],
              ['wake', 'Wake up'],
              ['after', 'After wake'],
            ])
          : '') +
          select('phaseMode', 'Mode', m, modeOpts(true)) +
          (turboLock
            ? metric('Turbo', temp(43) + ' · 100%') +
              info(fixed ? '10 minutes in a saved sequence.' : 'Choose up to 10 minutes in a nap.') +
              (issue ? btn('resetTurbo', 'Use fixed Turbo settings', 'soft full') : '')
            : bad
              ? note('Outside profile limits', 'Adjust limits or choose another mode.', 'warn')
              : (m === 'pause'
                  ? note(
                      'No airflow · 0%',
                      'This step keeps its duration. ' +
                        (f.original
                          ? 'Raise the fan to restore ' + names[f.original.mode] + '.'
                          : 'Choose a running mode to add airflow.')
                    )
                  : m === 'turbo'
                    ? metric('Fixed Turbo temperature', temp(43))
                    : range('f.x.t', 'Temperature', x.t, lo, hi, quick ? 1 : 0.5, 'temp', m)) +
                (m !== 'pause' || f.original
                  ? range('f.x.f', 'Fan speed', x.f, 0, max, 5, '%', f.original?.mode || m, false, min) +
                    info('0% leaves this time slot silent.' + (min > 5 ? ' Running fan starts at ' + min + '%.' : ''))
                  : '')) +
          (fixed
            ? ''
            : stepper('f.x.d', 'Duration', x.d, 1, cap, 1, 'min') +
              durationInput('f.x.d', x.d, cap) +
              choose(
                'f.x.d',
                x.d,
                [5, 10, 15, 20, 30, 45, 60].filter(n => n <= cap).map(n => [n, n + 'm']),
                'chips'
              )) +
          (issue
            ? note('Review this step', issue, 'warn')
            : x.d > cap
              ? note('Maximum ' + duration(cap), 'Shorten this step.', 'warn')
              : '') +
          btn('phaseSave', f.i < 0 ? 'Add step' : 'Save step', 'solid full', offIf(bad || !!issue || x.d > cap)) +
          (f.i >= 0 ? btn('phaseRemove', 'Remove step', 'danger full') : ''),
      ];
    }
    function stageGroup(k, p) {
      return card(
        phaseNames[k],
        phaseRows(k, p[k]) + btn('phase:' + k + ':new', 'Add step', 'soft full'),
        info(duration(sum(p[k], x => x.d)))
      );
    }
    function editor() {
      let p = ui.editor,
        m = p.mid,
        cat = m.mode,
        turbo = cat === 'turbo',
        from = ui.fromDay,
        used = assigned(p.id),
        share = used.length > 1 || s.auto.profile === p.id;
      const a = compile(p, p.bed, nextAt(p.bed, p.usual)),
        exists = !!findProfile(p.id);
      let disabled = a.error || !p.name.trim();
      return (
        top(exists ? 'Edit profile' : 'New profile', btn('profileSave', 'Save', 'tiny', offIf(disabled))) +
        (exists ? btn('profileCompare', 'Compare with saved profile', 'outline full') : '') +
        (exists
          ? note(
              'Future nights',
              esc(impact(p)) + (s.run?.profile?.id === p.id ? ' The running plan stays as it is.' : '')
            )
          : '') +
        card(
          '',
          textField('ui.editor.name', 'Profile name', p.name) +
            info('Next scheduled bedtime · ' + dh(nextAt(s.now, p.bed))) +
            graph(a) +
            choose(
              'ui.editor.season',
              p.season || 'none',
              [
                ['none', 'Any time'],
                ['summer', 'Summer'],
                ['winter', 'Winter'],
                ['spring', 'Spring/autumn'],
              ],
              'chips'
            ) +
            timeField('ui.editor.bed', 'Usual bedtime', p.bed) +
            timeField('ui.editor.usual', 'Usual wake', p.usual) +
            toggle('ui.editor.alarm', 'Follow eligible phone alarms', p.alarm) +
            (p.alarm
              ? toggle(
                  'ui.editor.guarded',
                  'Limit alarms to my usual wake time',
                  !!p.guarded,
                  'Only follow alarms inside two hours of the usual wake time.'
                )
              : '') +
            toggle('ui.editor.protect', 'Lock wake after starting', p.protect)
        ) +
        stageGroup('start', p) +
        card(
          'Middle',
          select('middleMode', 'Mode', m.mode, modeOpts(false)) +
            range('ui.editor.mid.steps', 'Ramp steps', m.steps, 1, 8, 1) +
            (turbo
              ? toggle(
                  'ui.editor.repeat',
                  'Repeat Turbo past 10 minutes',
                  p.repeat,
                  'Off shares ten minutes across the entire Middle.'
                ) +
                note(
                  turboTotal(a) + ' min of Turbo',
                  p.repeat ? 'Repeat explicitly enabled.' : 'The remaining Middle runs as Heat.',
                  'ok'
                ) +
                range('ui.editor.mid.f', 'Fan at start', m.f, p.min, p.max, 5, '%', 'heat') +
                range('ui.editor.mid.to', 'Fan at end', m.to, p.min, p.max, 5, '%', 'heat')
              : range('ui.editor.mid.t', 'Starting temperature', m.t, ...temps[cat], 0.5, 'temp', cat) +
                range('ui.editor.mid.tTo', 'Ending temperature', m.tTo, ...temps[cat], 0.5, 'temp', cat) +
                range('ui.editor.mid.f', 'Starting fan', m.f, p.min, p.max, 5, '%', cat) +
                range('ui.editor.mid.to', 'Ending fan', m.to, p.min, p.max, 5, '%', cat)) +
            toggle(
              'ui.editor.mid.quiet',
              'Quiet middle steps',
              m.quiet,
              'Set separate settling, asleep and wake-up periods.'
            ) +
            (m.quiet
              ? range('ui.editor.mid.settle', 'Settling time', m.settle ?? 30, 0, 180, 5, 'min') +
                range('ui.editor.mid.quietFan', 'Asleep fan', m.quietFan, p.min, p.max, 5, '%') +
                range('ui.editor.mid.rise', 'Time to wake up', m.rise ?? 40, 0, 180, 5, 'min') +
                info('The initial fan lasts through settling. The final fan is reserved for waking up.')
              : '')
        ) +
        stageGroup('wake', p) +
        stageGroup('after', p) +
        card(
          'Profile limits',
          range('ui.editor.min', 'Minimum fan', p.min, 5, p.max, 5, '%') +
            range('ui.editor.max', 'Maximum fan', p.max, p.min, 100, 5, '%') +
            range('ui.editor.tmin', 'Minimum temperature', p.tmin, 19, p.tmax, 0.5, 'temp') +
            range('ui.editor.tmax', 'Maximum temperature', p.tmax, p.tmin, 43, 0.5, 'temp') +
            btn('limitsReset', 'Reset limits', 'tiny full')
        ) +
        card(
          'Programme preview',
          stats(['Bed', hm(a.start)], ['Wake', hm(a.wake)], ['Off', hm(a.end)]) +
            (a.error ? note('Review the plan', a.error, 'warn') : '') +
            (exists ? info(esc(impact(p))) : '') +
            (from != null ? btn('saveCopy', 'Save copy for ' + days[from] + 's', 'solid full', offIf(disabled)) : '') +
            btn(
              'profileSave',
              exists && share ? 'Save shared profile' : 'Save profile',
              from != null ? 'outline full' : 'solid full',
              offIf(disabled)
            )
        )
      );
    }
    function editProfile(id, from = null) {
      const base = findProfile(id);
      ui.editor = base
        ? copy(base)
        : routine(uid(), 'My night', [ph('cool', 22, 60, 20)], middle('cool', 22, 50, 25), [ph('heat', 30, 35, 15)]);
      ui.fromDay = from;
      ui.priorDraft = null;
      editorCheckpoint();
      changePage('editor');
    }
    function saveProfile(asCopy = false) {
      let p = copy(ui.editor),
        i = s.profiles.findIndex(x => x.id === p.id),
        original = s.profiles[i],
        d = ui.fromDay;
      if (!p.name.trim() || compile(p, p.bed, nextAt(p.bed, p.usual)).error) return tip('Check the profile first.');
      if (asCopy) {
        p.id = uid();
        p.name = (p.name + ' · ' + days[d]).slice(0, 40);
        p.star = false;
        i = -1;
      }
      function bounded(x) {
        return {
          ...x,
          ...normalize(x, p),
        };
      }
      for (let k of ['start', 'wake', 'after']) p[k] = p[k].map(bounded);
      if (i < 0) s.profiles.push(p);
      else s.profiles[i] = p;
      if (asCopy) {
        reviseAssignments(() => {
          s.weekly[d] = p.id;
        });
        ui.weekPick = p.id;
      }
      if (
        original &&
        chosen().id === original.id &&
        !asCopy &&
        Object.keys(s.edits).length &&
        JSON.stringify(original) !== JSON.stringify(p)
      ) {
        let keep = matchedEdits(original, p, s.edits);
        if (Object.keys(keep).length !== Object.keys(s.edits).length)
          journal('Review tonight’s steps', 'Incompatible one-night edits were cleared.', 'warn');
        s.edits = keep;
      }
      ui.editorStart = null;
      if (ui.drafts) {
        delete ui.drafts[ui.editor.id];
        if (ui.priorDraft) delete ui.drafts[ui.priorDraft];
      }
      closeSheet();
      backPage();
      tip(asCopy ? 'Saved for ' + days[d] + 's · other nights unchanged' : 'Profile saved · future nights');
    }
    function profileMenu(f) {
      const p = findProfile(f.id),
        bound = profileBlock(p.id);
      const pos = s.profiles.indexOf(p);
      return [
        esc(p.name),
        info(esc(impact(p))) +
          btn('editor:' + p.id, 'Edit', 'outline full') +
          btns(
            btn('moveProfile:' + p.id + ':-1', 'Move up', 'outline', offIf(pos === 0)),
            btn('moveProfile:' + p.id + ':1', 'Move down', 'outline', offIf(pos === s.profiles.length - 1))
          ) +
          (baseProfiles().some(x => x.id === p.id)
            ? btn('restoreBuiltins:' + p.id, 'Reset profile', 'ghost full')
            : '') +
          btn('duplicate:' + p.id, 'Duplicate profile', 'soft full') +
          btn('makeDefault:' + p.id, 'Use as default', 'outline full') +
          btn('saveSlot:' + p.id, 'Keep in a BedJet slot', 'outline full') +
          btn('exportProfile:' + p.id, 'Export preview profile', 'outline full') +
          btn('removeProfile:' + p.id, 'Remove profile', 'danger full', offIf(bound || s.profiles.length === 1)) +
          (bound ? info(esc(bound)) : ''),
      ];
    }
    Object.assign(screenMap, {
      profiles: homeProfiles,
      week,
      editor,
    });
    Object.assign(sheetMap, {
      phase: phaseEditor,
      pMenu: profileMenu,
      shareConfirm: f => [
        'Save shared profile?',
        note(esc(ui.editor.name), esc(impact(ui.editor)), 'warn') +
          info('The existing running programme will remain unchanged.') +
          (ui.fromDay != null ? btn('saveCopy', 'Save copy for ' + days[ui.fromDay] + 's', 'solid full') : '') +
          btn('profileYes', 'Save shared profile', 'outline full') +
          btn('close', 'Keep editing', 'ghost full'),
      ],
      removeProfile: removalSummary,
      slotWrite: f => [
        'Keep a fixed programme',
        select('f.slot', 'Simulated slot', f.slot, [
          [1, 'Slot 1'],
          [2, 'Slot 2'],
          [3, 'Slot 3'],
        ]) +
          note(
            'Replace the current slot?',
            esc(device().slots[f.slot - 1]?.name || 'Empty slot') + ' · The original contents are kept for recovery.'
          ) +
          btn('slotYes', 'Save to simulated unit', 'solid full', offIf(!online() || !!s.run)),
      ],
    });
    Object.assign(handlers, {
      star(id) {
        const p = findProfile(id);
        p.star = !p.star;
      },
      weekday(i) {
        ui.reviewDay = +i;
        ui.weekPick = s.weekly[i];
        ui.scrollPage = 0;
      },
      assignWeek() {
        reviseAssignments(() => {
          s.weekly[ui.reviewDay] = ui.weekPick ?? s.weekly[ui.reviewDay];
        });
        tip('Saved for ' + days[ui.reviewDay] + 's · Auto-start unchanged');
      },
      weekEdit() {
        editProfile((ui.weekPick ?? s.weekly[ui.reviewDay]) || s.fallback, ui.reviewDay);
      },
      editor(id) {
        editProfile(id);
      },
      pMenu(id) {
        show('pMenu', {
          id,
        });
      },
      duplicate(id) {
        let p = copy(findProfile(id));
        p.id = uid();
        p.name = p.name.slice(0, 32) + ' (copy)';
        p.star = false;
        closeSheet();
        ui.editor = p;
        ui.fromDay = null;
        ui.priorDraft = null;
        editorCheckpoint();
        changePage('editor');
      },
      makeDefault(id) {
        reviseAssignments(() => {
          s.fallback = id;
        });
        closeSheet();
        tip('Default profile updated');
      },
      removeProfile(id) {
        show('removeProfile', {
          id,
          stamp: removalToken(id),
        });
      },
      removeYes() {
        const why = removeDemoProfile(ui.form);
        if (showError(why)) return;
        closeSheet();
        tip('Profile and its links removed');
      },
      profileSave() {
        const p = ui.editor;
        if (findProfile(p.id) && (assigned(p.id).length > 1 || p.id === s.auto.profile)) show('shareConfirm');
        else saveProfile();
      },
      profileYes() {
        saveProfile();
      },
      saveCopy() {
        saveProfile(true);
      },
      phase(k, i) {
        const x = copy(i === 'new' ? ph('cool', 22, 40, 20) : stepList(k)[i]);
        const original = k === 'napSteps' ? skippedNapSource(x) : null;
        show('phase', {
          k,
          i: i === 'new' ? -1 : +i,
          x,
          ...(original
            ? {
                original,
              }
            : {}),
        });
      },
      resetTurbo() {
        if (ui.modal === 'phase' && ui.form.x.mode === 'turbo') ui.form.x = copy(defaults.turbo);
      },
      phaseSave() {
        const { k, i, x } = ui.form,
          xs = stepList(k);
        if (k === 'steps' && showError(quickStepIssue(x))) return;
        if (i < 0 && xs.length >= 32) return showError('A programme holds up to 32 steps.');
        if (k === 'napSteps' && x.mode === 'pause' && ui.form.original) {
          x.skipFrom = ui.form.original;
          if (!skippedNapSource(x)) return showError('Review the duration before saving this step.');
        }
        if (i < 0) xs.push(x);
        else xs[i] = x;
        tidyNap(k);
        closeSheet();
      },
      up(k, i) {
        const xs = stepList(k);
        let j = +i ? +i - 1 : 1;
        [xs[i], xs[j]] = [xs[j], xs[i]];
        tidyNap(k);
      },
      phaseRemove() {
        const { k, i } = ui.form;
        stepList(k).splice(i, 1);
        tidyNap(k);
        closeSheet();
      },
      limitsReset() {
        Object.assign(ui.editor, {
          min: 5,
          max: 100,
          tmin: 19,
          tmax: 43,
        });
      },
      saveSlot(id) {
        show('slotWrite', {
          id,
          slot: s.slot === 1 ? 2 : 1,
        });
      },
      slotYes() {
        const f = ui.form,
          p = findProfile(f.id);
        slotWrite(f.slot, compile(p, p.bed, nextAt(p.bed, p.usual)));
        closeSheet();
        tip('Saved in simulated slot ' + f.slot);
      },
      slotRestore(i) {
        device().slots[i] = device().original[i];
        delete device().original[i];
        tip('Original slot restored');
      },
      exportProfile(id) {
        download(
          'Nocturne-preview-profile.json',
          JSON.stringify(
            {
              preview: true,
              profile: findProfile(id),
            },
            null,
            2
          ),
          'application/json'
        );
      },
    });
    fields.phaseMode = k => {
      delete ui.form.original;
      if (ui.form.k === 'steps' && k === 'turbo') {
        ui.form.x = copy(defaults.turbo);
        return;
      }
      ui.form.x = normalize(
        {
          ...usual[k],
          d: Math.min(ui.form.x.d, maxTime(k, usual[k].t, usual[k].f)),
        },
        ui.page === 'editor' ? ui.editor : null
      );
    };
    fields['f.x.f'] = v => {
      const f = ui.form;
      if (ui.modal === 'phase') {
        if (!v && f.x.mode !== 'pause') {
          f.original = copy(f.x);
          f.x = ph('pause', null, 0, f.x.d);
          return;
        }
        if (v && f.x.mode === 'pause' && f.original) {
          f.x = {
            ...f.original,
            d: f.x.d,
          };
          delete f.original;
          if (f.k === 'napSteps' && f.x.mode === 'turbo') v = 100;
        }
      }
      f.x.f = v;
      f.x.d = Math.min(f.x.d, maxTime(f.x.mode, f.x.t, v));
    };
    fields.middleMode = k => {
      let x = ui.editor.mid,
        orig = usual[k];
      Object.assign(x, {
        mode: k,
        t: orig.t,
        tTo: orig.t,
      });
      if (k !== 'turbo') ui.editor.repeat = false;
    };
    // === Schedule, settings and help ===
    function autoSummary() {
      let n = autoPlan();
      if (n.error) return jump('page:auto', 'alarm', 'Review Auto-start', n.error);
      const skipped = s.auto.skip === n.key,
        fromNap = skipsForNap(s.auto, n);
      return card(
        'Next Auto-start',
        stats(['Start', dh(n.at)], ['Wake', n.reason ? '—' : hm(n.wake)]) +
          info(esc(n.p.name) + ' · ' + (n.reason || n.source)) +
          btns(
            fromNap
              ? btn('page:ticket', 'Review nap', 'outline')
              : btn('skipAuto', skipped ? 'Undo skip' : 'Skip once', 'outline'),
            btn('page:auto', 'Review', 'ghost')
          )
      );
    }
    function autoView() {
      const a = ui.auto || copy(s.auto),
        n = autoPlan(a),
        p = findProfile(a.profile);
      const blocked = (a.wake === 'alarm' && a.fallback === 'ask') || n.error || a.days.length === 0;
      return (
        top('Auto-start', btn('saveAuto', 'Save', 'tiny', offIf(blocked))) +
        card(
          a.rule === 'fixed' ? 'Start date' : 'Night before wake',
          toggle('ui.auto.enabled', 'Enable in this demo', a.enabled, 'Only the simulated clock can start a night.') +
            select(
              'ui.auto.profile',
              'Profile',
              a.profile ?? '',
              p ? profOpts() : [['', 'Choose a profile'], ...profOpts()]
            ) +
            choose('ui.auto.rule', a.rule, [
              ['fixed', 'Fixed bedtime'],
              ['before', 'Before wake'],
            ]) +
            (a.rule === 'fixed'
              ? timeField('ui.auto.at', 'Start at', a.at)
              : range('ui.auto.before', 'Time before wake', a.before, 60, 1080, 30, 'min')) +
            autoDays(a) +
            info(
              a.rule === 'fixed'
                ? 'Friday at 00:15 starts early on Friday.'
                : 'Select the night before wake, including starts after midnight.'
            ) +
            (a.days.length
              ? jump('customStart', 'alarm', 'Start times by day', Object.keys(a.perDay || {}).length + ' custom days')
              : '') +
            toggle('ui.auto.onlyCharge', 'Only while charging', a.onlyCharge) +
            toggle(
              'ui.auto.remind',
              'Remind 30 minutes before a start',
              !!a.remind,
              'Shown in the simulation when notifications are on.'
            )
        ) +
        card(
          'Wake rule',
          select('ui.auto.wake', 'Wake from', a.wake, [
            ['alarm', 'Phone alarm'],
            ['usual', 'Usual wake'],
            ['specific', 'Fixed wake'],
          ]) +
            (a.wake === 'alarm'
              ? jump('alarmSheet', 'alarm', 'Sample alarm', s.alarm != null ? hm(s.alarm) : 'No alarm') +
                info('Eligible window · ' + (n.window || s.guard).map(hm).join('–')) +
                '<b>If there’s no eligible alarm</b>' +
                choose('ui.auto.fallback', a.fallback, [
                  ['skip', 'Skip start'],
                  ['usual', 'Use ' + hm(n.p?.rule?.usual ?? p?.usual ?? 420)],
                ]) +
                (a.fallback === 'ask'
                  ? note('Choose a fallback', 'Decide what happens without a suitable alarm.', 'warn')
                  : '')
              : a.wake === 'specific'
                ? timeField('ui.auto.specific', 'Wake at', a.specific)
                : metric('Usual wake', p ? hm(p.usual) : 'Choose a profile'))
        ) +
        card(
          'Next occurrence',
          n.error
            ? note('Check the schedule', n.error, 'warn')
            : stats(['Start', dh(n.at)], ['Wake', n.reason ? '—' : dh(n.wake)]) +
                (n.reason
                  ? note('Skip start', n.reason, 'warn')
                  : note(n.source, esc(p.name) + ' · Off ' + dh(n.p.end), 'ok')) +
                info(
                  esc(device().name) + ' · ' + (a.enabled ? 'Simulated start enabled' : 'Preview only · Auto-start off')
                )
        ) +
        btn('startWeek', 'Preview seven days', 'outline full', offIf(blocked)) +
        btn('saveAuto', 'Save schedule', 'solid full', offIf(blocked)) +
        (s.autoResult ? note('Last scheduled result', esc(s.autoResult)) : '') +
        (s.auto.enabled ? btn('runAuto', 'Advance to saved start', 'outline full') : '') +
        toggle('s.charged', 'Simulate phone charging', s.charged)
      );
    }
    function recordDetail() {
      let r = recordFor(ui.rec),
        rev = versions(r),
        v = rev.at(-1);
      return (
        top('Night details') +
        card(
          esc(r.name),
          info(date(r.start) + ' · ' + recordTimes(r)) +
            stats(
              [r.endState === 'unknown' ? 'Planned duration' : 'Programme time', duration(r.elapsed)],
              ['Recorded sleep', r.asleep && s.health ? duration(r.asleep) : '—']
            ) +
            uncertainty(r) +
            (r.playback || (r.asleep && s.health) ? historyTrack(r, sleepPieces(r)) : '') +
            (r.playback ? btn('coverage:' + r.key, 'Reading coverage', 'soft full') : '') +
            (r.type === 'night'
              ? btn(
                  'checkin:' + r.key,
                  s.savedCheckins[r.key] ? 'Edit check-in · ' + esc(s.savedCheckins[r.key].feel) : 'Morning check-in',
                  'soft full'
                )
              : '')
        ) +
        card(
          'Last applied plan',
          strip(v.stages) +
            info(
              rev.length +
                ' saved ' +
                (rev.length === 1 ? 'version' : 'versions') +
                ' · Programme timings are separate from observed sleep.'
            ) +
            v.stages.map(x => metric(hm(x.at) + ' · ' + duration(x.d), level(x))).join('') +
            btn('csvFor:' + r.key, 'Review CSV', 'outline full') +
            btn('exportEvidence:' + r.key, 'Preview history row', 'outline full')
        ) +
        card('Events', r.events.map(e => metric(hm(e.at), esc(e.detail))).join(''))
      );
    }
    function csvPage() {
      const r = recordFor(ui.rec),
        revs = versions(r),
        i = Math.min(ui.rev, revs.length - 1),
        rows = csvRows(r, false, i);
      return (
        top('History export') +
        card(
          esc(r.name),
          (String(ui.rec).startsWith('sample') || ui.rec === 'example'
            ? choose('ui.historyType', ui.historyType || 'initial', [
                ['legacy', 'Legacy'],
                ['initial', 'Initial'],
                ['revised', 'Revised'],
              ])
            : '') +
            (revs.length > 1
              ? select(
                  'ui.rev',
                  'Plan version',
                  i,
                  revs.map((v, k) => [k, 'v' + k + ' · ' + hm(v.wake)])
                )
              : '') +
            stats(['Stage rows', rows.length], ['Planned', duration(sum(rows, r => r[6]))]) +
            info('One row per stage per version. A pause has 0% fan and a blank target. Revised plans are separate.') +
            '<table><thead><tr><th>Time</th><th>Mode</th><th>°C</th><th>Fan</th><th>Min</th></tr></thead><tbody>' +
            rows
              .map(
                a =>
                  '<tr><td>' +
                  a[2] +
                  '</td><td>' +
                  a[3] +
                  '</td><td>' +
                  a[4] +
                  '</td><td>' +
                  a[5] +
                  '%</td><td>' +
                  a[6] +
                  '</td></tr>'
              )
              .join('') +
            '</tbody></table>' +
            summary('Preview CSV', '<pre class="code">' + esc(asCsv(r, false, i)) + '</pre>') +
            btn('csvDownload', 'Download selected CSV', 'solid full') +
            (revs.length > 1 ? btn('csvDownload:all', 'Export all versions', 'outline full') : '')
        )
      );
    }
    function sleepChart() {
      const data = [
        [1, 18],
        [0, 28],
        [2, 40],
        [1, 12],
        [3, 5],
        [1, 23],
        [0, 20],
        [1, 22],
        [2, 44],
        [1, 25],
        [0, 31],
        [1, 8],
        [3, 8],
        [1, 12],
        [2, 24],
        [1, 30],
        [0, 49],
      ];
      const tones = ['#9a8fe0', '#62b3ef', '#5892bb', '#f6ae89'];
      return (
        '<div class="historyChart" role="img" aria-label="Illustration of alternating light, deep, REM and awake intervals">' +
        data
          .map(([i, n]) => '<i style="--n:' + n + ';--top:' + (30 - i * 20) + 'px;--clr:' + tones[i] + '"></i>')
          .join('') +
        '</div><small>Illustrative stages · Deep, light, REM and awake</small>'
      );
    }
    function sleep() {
      let x = sleepExample(ui.interval, ui.tracker, ui.compare),
        normal = ui.interval === 'night';
      return (
        top('Health Connect') +
        jump('page:permissions', 'shield', 'Data and permissions', 'Sample sources only') +
        toggle('s.health', 'Health Connect sample', s.health, 'No health data is read from your phone.') +
        (s.health
          ? toggle(
              's.allowedSleepExport',
              'Include sample sleep in history export',
              s.allowedSleepExport,
              'Only affects the summary CSV you choose to download.'
            ) +
            card(
              'Time asleep',
              '<div class="number">' +
                duration(x.total) +
                '</div>' +
                (normal
                  ? sleepChart()
                  : strip([
                      {
                        d: x.total,
                        mode: 'cool',
                      },
                    ])) +
                stats(
                  ['In bed', duration(x.elapsed)],
                  ['Efficiency', Math.round((100 * x.total) / x.elapsed) + '%'],
                  ['BedJet', normal || ui.interval === 'eight' ? '8 h 20' : '5 min']
                ) +
                info('Gaps are excluded. Intervals are merged in seconds and rounded once.')
            ) +
            card(
              'Tracker data',
              select('ui.interval', 'Example', ui.interval, [
                ['night', 'Last night'],
                ['short', '1 × 3 min'],
                ['halves', '2 × 90 sec'],
                ['split', '6 × 30 sec'],
                ['eight', '320 × 90 sec'],
              ]) +
                toggle('ui.compare', 'Second tracker', ui.compare, 'Same sleep reported by two sources.') +
                (ui.compare
                  ? choose('ui.tracker', ui.tracker, [
                      ['watch', 'Watch'],
                      ['ring', 'Ring'],
                      ['both', 'Both'],
                    ])
                  : '') +
                metric('Raw intervals', x.count) +
                metric('Previous total per tracker', duration(x.original)) +
                metric('Corrected total', duration(x.total))
            )
          : note('Sample data hidden', 'BedJet use remains available.'))
      );
    }
    function backupPage() {
      const b = s.backup,
        n = ui.backupSize,
        count = historyWindow(n).count;
      return (
        top('Backups') +
        card(
          'Last verified full copy',
          stats(['Checked', b.last], ['Records', b.count], ['Parts', b.parts]) +
            (b.error
              ? note('Last full attempt failed', b.error, 'warn')
              : note('Full copy verified', 'Settings, profiles and history included.', 'ok')) +
            (b.partial
              ? info('Separate settings and profiles copy checked at ' + b.partial + '. No history included.')
              : '') +
            btn('page:restore', 'Review a restore', 'soft full') +
            btn('downloadBackup', 'Download preview backup', 'outline full') +
            info('Preview copies work with sample data in this browser. Keep them separate from Android backups.')
        ) +
        card(
          'Create a copy',
          select('ui.backupSize', 'Date range', n, [
            [330, '330 days'],
            [365, '365 days'],
          ]) +
            metric('History parts', Math.ceil(count / 90)) +
            info(
              count +
                ' records from the last ' +
                Math.min(n, s.historyDays) +
                ' days. Multiple sessions on one date are kept.'
            ) +
            toggle(
              'ui.damaged',
              'Simulate a damaged part',
              ui.damaged,
              'Fail verification of the ' + (count > 90 ? 'second' : 'first') + ' history part.'
            ) +
            btn('verifyFull', 'Check and save full copy', 'solid full') +
            btn('verifyPartial', 'Copy settings and profiles only', 'outline full') +
            info(
              'Each part is checked before replacing the previous copy. The browser keeps the latest full copy where storage is available.'
            )
        ) +
        snapshotView()
      );
    }
    function restoreView() {
      let { b, full, incoming, old, replace, safe, kept, dropped, next } = comparison(),
        settings = b.meta.settings;
      const afterDay = i => settings.profiles.find(p => p.id === (settings.weekly[i] || settings.fallback));
      const changed = days
        .map((d, i) => [d, profileOn(i), afterDay(i)])
        .filter(([, a, b]) => a.id !== b.id || JSON.stringify(a) !== JSON.stringify(b));
      const effective = full ? next : incoming,
        prior = full ? findProfile(next?.id) : old,
        n = autoPlan();
      return (
        top('Review restore') +
        card(
          'Source',
          filePicker() +
            select('ui.restoreFrom', 'Preview copy', ui.restoreFrom || 'full', [
              ['full', 'Last verified'],
              ...(partialData ? [['partial', 'Profiles copy']] : []),
              ...(ui.upload ? [['file', ui.uploadTitle || 'Selected file']] : []),
            ]) +
            (!b.meta.partial
              ? choose('ui.restoreKind', ui.restoreKind, [
                  ['full', 'Full restore'],
                  ['profiles', 'Profiles only'],
                ])
              : ui.restoreFrom === 'file' && ui.profileOnly
                ? info('One preview profile · no history.')
                : info('Settings and profiles copy · no history.') +
                  choose('ui.restoreKind', ui.restoreKind, [
                    ['settings', 'Restore settings'],
                    ['profiles', 'Profiles only'],
                  ])) +
            (full
              ? metric('History', b.meta.partial ? 'Existing nights kept' : b.meta.n + ' records')
              : select(
                  'ui.importId',
                  'Profile',
                  incoming.id,
                  settings.profiles.map(p => [p.id, p.name])
                ) +
                (old
                  ? choose('ui.strategy', ui.strategy, [
                      ['copy', 'Add as copy'],
                      ['replace', 'Replace'],
                    ])
                  : ''))
        ) +
        btn('restoreDiff', 'Compare key changes', 'outline full', offIf(!!(ui.fileIssue || ui.reading))) +
        card(
          'What will change',
          heading(esc(effective.name)) +
            metric('Current opening', prior?.start[0] ? level(prior.start[0]) : '—') +
            metric('Backup opening', effective.start[0] ? level(effective.start[0]) : '—') +
            (full
              ? protectedSettings(settings) +
                note(
                  'Auto-start will be disabled',
                  'Saved schedules need review. Pending nap starts will be cleared.',
                  'warn'
                ) +
                metric('Saved profiles', settings.profiles.length) +
                metric('Default', esc(settings.profiles.find(x => x.id === settings.fallback)?.name)) +
                (changed.length
                  ? summary(
                      'Affected evenings · ' + changed.length,
                      changed
                        .map(([d, a, b]) =>
                          metric(
                            d,
                            esc(a.name) + (a.id === b.id && a.name === b.name ? ' · updated' : ' → ' + esc(b.name))
                          )
                        )
                        .join('')
                    )
                  : info('Weekly profiles stay the same.')) +
                info(
                  b.meta.partial
                    ? 'Your recorded nights will stay as they are.'
                    : 'Recent records are restored. Other nights use the demo history.'
                )
              : replace
                ? note('Shared profile will change', esc(impact(old)), 'warn')
                : note('Current assignments stay the same', 'The imported profile gets its own copy.', 'ok')) +
            (s.auto.enabled && n.at && (full || (replace && old.id === s.auto.profile))
              ? metric('Next Auto-start', dh(n.at) + (full ? ' · disabled' : ' · review changes'))
              : '') +
            (full && s.ticket ? metric('Scheduled nap', dh(s.ticket.at) + ' · cleared') : '') +
            (full && s.resume ? info('The stopped night will no longer be available to resume.') : '') +
            (full
              ? metric(
                  'Tonight’s profile',
                  esc(chosen().name) + (chosen().id === next.id ? ' · kept' : ' → ' + esc(next.name))
                )
              : '') +
            (s.wakeOverride != null ? metric('One-night wake', hm(s.wakeOverride) + ' · kept') : '') +
            metric('Current wake window', (s.window || s.guard).map(hm).join('–')) +
            metric(
              'After restore',
              (s.window || (full ? settings.guard : s.guard)).map(hm).join('–') +
                (s.window ? ' · kept for tonight' : '')
            ) +
            (Object.keys(s.edits).length
              ? note(
                  safe ? 'Compatible edits kept' : 'Review tonight’s edits',
                  safe
                    ? 'All edited stages still match.'
                    : Object.keys(kept).length + ' kept. ' + dropped.length + ' incompatible edits will be cleared.',
                  safe ? 'ok' : 'warn'
                )
              : '') +
            (s.run || s.manual ? info('Finish the current run before restoring.') : '') +
            btn(
              'restoreConfirm',
              'Review and confirm',
              'solid full',
              offIf(!!(s.run || s.manual || queue || ui.fileIssue || ui.reading))
            )
        )
      );
    }
    function settings() {
      return (
        pageTitle('Settings') +
        jump('findSetting', 'list', 'Find a setting', 'Search by task or keyword') +
        settingsGroup(
          'Sleep & alarms',
          jump(
            'page:protection',
            'bell',
            'Wake protection',
            s.guardOn ? 'Usual window · ' + s.guard.map(hm).join('–') : 'Programme rules'
          ) +
            jump(
              'page:nightSettings',
              'alarm',
              'Wake & reminders',
              sourceName() + ' · Auto-start ' + (s.auto.enabled ? 'on' : 'off')
            ) +
            jump(
              'page:history',
              'moon',
              'Night history',
              s.records.length ? s.records.length + ' recorded in this demo' : 'Review or export sample nights'
            ) +
            jump('page:sleep', 'heart', 'Health Connect', s.health ? 'Sample sleep data' : 'Off')
        ) +
        settingsGroup(
          'Your setup',
          jump(
            'page:device',
            'bt',
            'BedJet 3',
            esc(device().name) +
              ' · ' +
              (online() ? 'Connected' : s.link === 'released' ? 'Released' : 'Offline') +
              ' · Slot ' +
              s.slot
          ) +
            jump(
              'page:appearance',
              'sun',
              'Appearance',
              palette[activePalette()][0] + ' · ' + (s.fahrenheit ? '°F' : '°C')
            ) +
            jump('page:widgets', 'box', 'Widgets', 'Layout, colours and shortcuts') +
            jump('page:setup', 'list', 'First night setup', 'Review your choices') +
            jump(
              'page:notifications',
              'bell',
              'Notifications',
              s.notifications ? 'Wake actions and lock screen' : 'Off'
            ) +
            jump('page:permissions', 'shield', 'Permissions', permissionCount() + ' of 4 allowed · simulated')
        ) +
        settingsGroup(
          'Data & support',
          jump(
            'page:backup',
            'box',
            'Profiles and backups',
            s.backup.error ? 'Last full attempt failed' : 'Last verified · ' + s.backup.last
          ) + jump('page:about', 'info', 'Help and about', '2.1.0 · Interactive web preview')
        ) +
        settingsGroup(
          'Shortcuts',
          jump(
            'page:auto',
            'alarm',
            'Auto-start',
            s.auto.enabled
              ? 'Enabled · ' + (s.auto.rule === 'before' ? duration(s.auto.before) + ' before wake' : hm(s.auto.at))
              : 'Off'
          ) +
            jump('page:ticket', 'alarm', 'Scheduled nap', esc(ticketName())) +
            jump('page:restore', 'import', 'Restore a backup', 'Review before applying') +
            jump('clock', 'refresh', 'Simulator', 'Clock, connection and test cases')
        )
      );
    }
    function deviceView() {
      const unit = device(),
        busy = !!(s.run || s.manual || queue);
      return (
        top('BedJet 3', btn('page:presets', 'Quick defaults', 'tiny')) +
        card(
          'Your BedJet',
          select(
            'deviceSwitch',
            'Selected unit',
            s.device,
            s.devices.map((d, i) => [i, d.name])
          ) +
            (busy ? info('Finish the active run before switching units.') : '') +
            metric(
              'Status',
              online() ? 'Connected' : s.link === 'released' ? 'Released' : !unit.known ? 'Forgotten' : 'Disconnected'
            ) +
            toggle('unitLights', 'Lights', unit.lights, '', !online()) +
            toggle('unitBeeps', 'Beeps', unit.beeps, '', !online()) +
            toggle(
              's.gradual',
              'Gradual fan changes',
              s.gradual,
              s.gradual
                ? 'A single release requests the new speed. The simulated fan ramps to it.'
                : 'Fan changes take effect immediately on release.'
            ) +
            btns(
              online() ? btn('release', 'Release control', 'outline') : btn('connect', 'Reconnect', 'soft'),
              btn('report', 'Device report', 'outline')
            ) +
            info(
              'Release another phone’s connection before taking control. Reconnecting does not replay pending actions.'
            )
        ) +
        card(
          'Programme slots',
          select('s.slot', 'Night slot', s.slot, [1, 2, 3]) +
            unit.slots
              .map(
                (x, i) =>
                  '<div class="between rule"><div><b>Slot ' +
                  (i + 1) +
                  '</b>' +
                  info(esc(x?.name || 'Empty')) +
                  '</div>' +
                  (i in unit.original
                    ? btn('slotRestore:' + i, 'Restore original', 'tiny', offIf(busy || !online()))
                    : '') +
                  '</div>'
              )
              .join('') +
            info(
              'Use a profile’s menu to keep a fixed programme in a slot. The original contents are retained for recovery.'
            )
        ) +
        jump('activity', 'list', 'Command log', 'Simulated events and confirmations') +
        btn('pairUnit', 'Choose a BedJet', 'outline full', offIf(busy)) +
        btn('forgetUnit', 'Forget this BedJet', 'danger full', offIf(busy || !unit.known))
      );
    }
    function appearance() {
      const opts = Object.keys(palette).map(k => [k, palette[k][0]]);
      const colours = (field, label) =>
        card(
          label,
          '<div class="paletteRow">' +
            opts
              .map(([k, n]) =>
                btn(
                  'pick:s.' + field + ':' + k,
                  '<i style="background:' +
                    palette[k][1] +
                    ';border-color:' +
                    palette[k][4] +
                    ';color:' +
                    (k === 'overcast' ? '#12385a' : '#f3f4ff') +
                    '">' +
                    (s[field] === k ? icon('check') : '') +
                    '</i>',
                  'colour ' + (s[field] === k ? 'picked' : ''),
                  'aria-label="' + esc(n) + '" aria-pressed="' + (s[field] === k) + '" title="' + esc(n) + '"'
                )
              )
              .join('') +
            '</div>',
          info(esc(palette[s[field]][0]))
        );
      return (
        top('Appearance') +
        choose(
          'themeMode',
          s.themeMode,
          [
            ['system', 'System'],
            ['light', 'Light'],
            ['dark', 'Dark'],
            ['scheduled', 'Scheduled'],
          ],
          'chips'
        ) +
        info('In use now · ' + palette[activePalette()][0]) +
        colours('theme', 'Night palette') +
        colours('dayTheme', 'Day palette') +
        (s.autoTheme
          ? card(
              'Schedule',
              timeField('s.from', 'Day starts', s.from) +
                timeField('s.to', 'Night starts', s.to) +
                (s.from === s.to ? info('Both times match. The day palette will stay on.') : ' ')
            )
          : '') +
        card(
          'Display',
          toggle('s.largeType', 'Larger text', !!s.largeType, 'Increase text and control labels in this preview.') +
            toggle('s.fahrenheit', 'Show °F', s.fahrenheit) +
            toggle('s.contrast', 'Higher contrast', s.contrast) +
            toggle('s.reduce', 'Reduce motion', s.reduce, 'Also follows your device’s reduced motion setting.') +
            toggle('s.durationWidth', 'Chart width by duration', s.durationWidth)
        ) +
        jump('page:widgets', 'box', 'Home screen widgets', 'Preview layout and colours')
      );
    }
    function nightSettings() {
      return (
        top('Wake & reminders') +
        card(
          'Alarms',
          jump(
            'alarmSheet',
            'alarm',
            esc(sourceName()),
            s.alarm == null
              ? 'Set a sample phone alarm'
              : exactPhoneTime() + (wakeAccepted(s.alarm, s.now, wakeRule()) ? ' · Eligible' : ' · Not used')
          ) +
            jump('alarmApps', 'list', 'Alarms from', alarmRuleName()) +
            btns(btn('checkAlarm', 'Re-check alarm', 'tiny'), btn('alarmHelp', 'How alarms are found', 'tiny')) +
            jump(
              'page:protection',
              'bell',
              'Wake protection',
              s.guardOn ? 'On · Locks after start' : 'Programme rules'
            ) +
            jump('page:notifications', 'shield', 'Wake buttons and lock screen')
        ) +
        card(
          'Bedtime',
          toggle('s.reminder', 'Bedtime reminder', s.reminder) +
            reminderControls() +
            jump('page:auto', 'alarm', 'Automatic starts', s.auto.enabled ? 'On' : 'Off')
        ) +
        card(
          'Recording',
          toggle('s.tracking', 'Keep night history', s.tracking) +
            select('s.historyDays', 'History range', s.historyDays, [
              [7, '7 days'],
              [30, '30 days'],
              [90, '3 months'],
              [365, '1 year'],
            ]) +
            info('Generated examples are limited to the selected range.')
        ) +
        jump('equipment', 'remote', 'Test sleep and wake', 'Preview the five-minute test')
      );
    }
    function about() {
      return (
        top('About Nocturne') +
        card(
          'Phone preview',
          info('Nocturne ' + esc(build.build) + ' · ' + esc(build.commit) + ' · ' + esc(build.generated)) +
            '<p>This web simulation uses sample nights. It never controls a real BedJet or reads phone alarms, Bluetooth, health records or Android settings.</p>' +
            info(
              'The clock is manual unless you press Play. Background execution, real sensor timing, widgets and notifications are simulated.'
            ) +
            info(
              nightConflict
                ? 'The saved night changed in another tab. This copy is temporary.'
                : canSave
                  ? 'Changes stay in this browser. An example is isolated from your own demo night.'
                  : 'Browser storage is unavailable. Changes only last until you reload.'
            ) +
            btn('resetPrompt', trial ? 'Reset this example' : 'Reset this preview', 'danger full')
        ) +
        diagnosticsView() +
        card(
          'Credits',
          info(
            'Original Nocturne artwork and icons © 2026 Willzy12h. Figtree and Bricolage Grotesque typefaces. Licence notices are included with the preview.'
          ) +
            '<a href="../licences/FIGTREE-OFL.txt" target="_blank" rel="noopener">Figtree licence</a><a href="../licences/BRICOLAGE-OFL.txt" target="_blank" rel="noopener">Bricolage licence</a><a href="https://github.com/Willzy12h/bedjet-android/blob/main/NOTICE" target="_blank" rel="noopener noreferrer">Third-party notices</a>'
        )
      );
    }
    Object.assign(screenMap, {
      auto: autoView,
      ticket: ticketView,
      history: historyPage,
      record: recordDetail,
      recap: weeklyRecap,
      csv: csvPage,
      sleep,
      backup: backupPage,
      restore: restoreView,
      settings,
      device: deviceView,
      nightSettings,
      appearance,
      notifications,
      about,
      permissions: permissionsPage,
      setup: setupPage,
    });
    Object.assign(sheetMap, {
      feedback,
      restoreConfirm: () => {
        const c = comparison();
        return [
          'Confirm preview restore',
          note(
            c.full
              ? c.b.meta.partial
                ? 'Restore profiles and settings?'
                : 'Restore the complete sample?'
              : c.replace
                ? 'Replace ' + esc(c.old.name) + '?'
                : 'Add a profile copy?',
            c.full
              ? 'Auto-start will be disabled. Lock-screen Off, permissions and sample CSV choices stay with the current phone. This replaces the other preview settings' +
                  (c.b.meta.partial ? ' and keeps your history.' : ' and history.')
              : c.replace
                ? esc(impact(c.old))
                : 'Your existing assignments will stay the same.',
            'warn'
          ) +
            btn(
              'restoreYes',
              c.full ? 'Restore preview' : c.replace ? 'Replace profile' : 'Add as copy',
              'solid full'
            ) +
            btn('close', 'Cancel', 'ghost full'),
        ];
      },
    });
    Object.assign(handlers, {
      autoDay(n) {
        n = +n;
        let d = ui.auto.days;
        ui.auto.days = d.includes(n) ? d.filter(x => x !== n) : [...d, n].sort();
      },
      saveAuto() {
        chooseAuto();
      },
      runAuto() {
        const a = autoPlan(s.auto, s.now + 1);
        if (!a.at || a.at - s.now > 2880) return tip('Use the clock to get closer to the scheduled day.');
        stepClock(a.at - s.now);
        goTab('tonight');
      },
      skipAuto() {
        const n = autoPlan();
        s.auto.skip = s.auto.skip === n.key ? null : n.key;
        checkAutoReminder(autoPlan());
        tip(s.auto.skip == null ? 'Skip cancelled' : 'One scheduled start skipped');
      },
      scheduleNap() {
        chooseNap();
      },
      cancelTicket() {
        releaseNapSkip();
        s.ticket = null;
        s.ticketNote = 'Cancelled · ' + hm(s.now);
        tip('Nap cancelled');
      },
      deliverNap() {
        if (!s.ticket || hasNapChanges()) return;
        let at = s.ticket.at + (s.sim.delivery === 'late' ? 1 : 0);
        if (at <= s.now) dispatchNap();
        else stepClock(at - s.now);
        ui.scrollPage = 0;
        if (s.run?.type === 'nap' && s.ticketNote.startsWith('Nap started')) goTab('tonight');
        tip(s.ticketNote);
      },
      toggleRecords() {
        ui.allRecords = !ui.allRecords;
      },
      record(k) {
        ui.rec = k;
        ui.historyType = 'initial';
        changePage('record');
      },
      csvFor(k) {
        ui.rec = k;
        ui.rev = versions(recordFor(k)).length - 1;
        changePage('csv');
      },
      csvDownload(kind) {
        let r = recordFor(ui.rec);
        download(
          'Nocturne-preview-stages.csv',
          asCsv(r, kind === 'all', Math.min(ui.rev, versions(r).length - 1)),
          'text/csv'
        );
      },
      verifyFull() {
        let ok = verifyLocal();
        tip(ok ? 'Full copy verified' : 'Full check failed · check copy status');
        ui.scrollPage = 0;
      },
      verifyPartial() {
        if (verifyLocal(true)) tip('Profiles and settings checked · no nights included');
        else tip('This settings copy could not be reopened');
        ui.scrollPage = 0;
      },
      downloadBackup() {
        download('Nocturne-browser-preview.json', JSON.stringify(baseBackup()), 'application/json');
      },
      restoreConfirm() {
        if (ui.fileIssue || ui.reading) return tip('Choose an intact copy first.');
        show('restoreConfirm');
      },
      restoreYes() {
        if (!showError(applyBackup())) {
          closeSheet();
          goTab('tonight');
          tip(s.status.head);
        }
      },
    });
    fields.deviceSwitch = v => {
      if (s.run || s.manual) return tip('Finish the active programme first.');
      if (queue) abandon('Unit changed.');
      s.device = +v;
      s.edits = {};
      s.resume = null;
      connection(device().known && s.bluetooth && s.nearby ? 'live' : 'lost');
    };
    fields['ui.historyType'] = v => {
      ui.historyType = v;
      ui.rev = 0;
    };
    fields['ui.restoreFrom'] = v => {
      ui.reading = null;
      ui.restoreFrom = v;
      ui.importId = null;
      ui.restoreKind = v === 'full' ? 'full' : 'profiles';
      ui.fileIssue = '';
    };
    // === Simulator ===
    function clockBtns() {
      const a = active(),
        output = nextOutputTime(),
        step = s.now + nextEvent(),
        extra = s.run && output > step;
      return (
        '<div class="chips">' +
        [1, 5, 15, 30, 60].map(n => btn('advance:' + n, '+' + n + 'm', '')).join('') +
        '</div>' +
        btns(
          btn(
            'advance:next',
            s.run
              ? step === a?.until
                ? 'Next step'
                : 'Next event'
              : s.manual || s.ticket
                ? 'Next change'
                : 'Skip 30 min',
            'soft'
          ),
          btn('play', playing ? 'Pause clock' : 'Play', 'outline')
        ) +
        (extra
          ? btn('advance:output', (output === s.run.end ? 'Off' : 'Next change') + ' · ' + hm(output), 'outline full')
          : '') +
        (s.run
          ? '<div class="chips">' +
            (a && a.until - s.now > 1 ? btn('advance:last', 'Last minute', '') : '') +
            (s.run.wake > s.now ? btn('advance:wake', 'Wake', '') : '') +
            btn('advance:end', 'Planned Off', '') +
            '</div>'
          : '')
      );
    }
    function clockPanel() {
      return [
        'Demo clock',
        '<div class="between"><div><div class="number">' +
          hm(s.now) +
          '</div>' +
          info(date(s.now)) +
          '</div>' +
          pill(playing ? 'Playing' : ui.hiddenClock ? 'Held' : 'Manual', 'accent') +
          '</div>' +
          clockHold() +
          info('Play advances one minute per second. It waits during edits and when this page is hidden.') +
          clockBtns() +
          jump('alarmSheet', 'alarm', 'Sample phone alarm', s.alarm == null ? 'None' : exactPhoneTime()) +
          jump('examples', 'list', 'Try a sample', 'Nights, naps, Remote and Bedside') +
          (trial ? btn('returnTrial', 'Return to my night', 'soft full') : '') +
          jump('simRemote', 'remote', 'Test the connection', 'Off queue, fan ramp and timer reports') +
          jump('activity', 'list', 'Command log', esc(s.log[0]?.message || 'No actions yet')) +
          (s.run?.temp
            ? select(
                's.sim.returnReport',
                'Return reading',
                s.sim.returnReport || 'ok',
                [
                  ['ok', 'Matched'],
                  ['none', 'No report'],
                  ['stale', 'Old reading'],
                  ['unit', 'Other BedJet'],
                  ['connection', 'Previous connection'],
                  ['step', 'Wrong step'],
                  ['different', 'Wrong programme'],
                ],
                'For this temporary return only.'
              )
            : '') +
          (s.run
            ? select('s.offset', 'Timer difference', s.offset, [
                [0, 'Matched'],
                [90, '90 seconds'],
                [91, '91 seconds'],
              ])
            : '') +
          btns(
            btn(online() ? 'disconnect' : 'connect', online() ? 'Lose signal' : 'Reconnect', 'outline'),
            btn('resetPrompt', trial ? 'Reset example' : 'Reset demo', 'danger')
          ),
      ];
    }
    // Keep the 2.0 simulator entries untouched. Import supported presets only into a fresh browser night.
    function carryOverDemo() {
      try {
        s.durationWidth = JSON.parse(localStorage.getItem('nocturne-step-width-v1')) === 'duration';
        const saved = JSON.parse(localStorage.getItem('nocturne-custom-presets-v1'));
        if (!Array.isArray(saved)) return;
        for (const item of saved) {
          if (!safeLabel(item?.name) || !Array.isArray(item.steps) || item.steps.length < 1 || item.steps.length > 32)
            continue;
          const steps = item.steps.map(x => {
            if (!isMap(x) || !['turbo', 'cool', 'heat', 'ext', 'dry', 'wait'].includes(x.mode)) return null;
            const mode = x.mode === 'ext' ? 'long_heat' : x.mode === 'wait' ? 'pause' : x.mode;
            return ph(mode, x.temp, x.fan, x.dur);
          });
          if (steps.some(x => !x || quickStepIssue(x))) continue;
          const preset = {
            name: item.name,
            steps,
          };
          if (!presetPlan(preset).error) s.presets.push(preset);
          if (s.presets.length >= 150) break;
        }
      } catch {}
      // Storage may be blocked, or an older browser entry may be unreadable.
    }
    const build = document.documentElement.dataset;
    const examples = [
      ['tonight', 'moon', 'Summer Cool', 'Tap a bar to edit it, then tap again to close.'],
      ['live', 'heat', 'Running Heat step', 'Adjust the temperature or set the fan to 0%.'],
      ['nap', 'alarm', 'Quick nap', 'Edit a running nap without changing tonight.'],
      ['schedule', 'alarm', 'Schedule a nap', 'Set a start time and choose the programme.'],
      ['remote', 'remote', 'Remote', 'Try a mode or a saved preset.'],
      ['bedside', 'moon', 'Bedside', 'Turn your phone sideways for a wider layout.'],
      ['recap', 'list', 'Weekly recap', 'Explore 7, 14 or 30 days.'],
    ];
    function exampleList() {
      return (
        '<div class="stack">' +
        examples.map(([key, icon, label, note]) => jump('example:' + key, icon, label, note)).join('') +
        '</div>'
      );
    }
    function setPath(query) {
      if (location.protocol !== 'file:')
        try {
          history.replaceState(history.state, '', location.pathname + query);
        } catch {}
    }
    function startExample(phone) {
      if (!trial && (queue || changingFan)) return tip('Wait for the current adjustment to finish.');
      const prev = trial?.saved || {
        s,
        undo: stageUndo,
        ui: {
          ...ui,
          modal: null,
          form: {},
          scrollPage: by('view').scrollTop,
        },
        serial,
        backupData,
        partialData,
      };
      if (queue) leaveRemote();
      cancelFan();
      clearStageUndo();
      playing = false;
      closeSheet();
      s = fresh();
      ui = newUI();
      backupData = null;
      partialData = null;
      serial = 0;
      trial = {
        saved: prev,
        phone,
      };
      for (const k of ['contrast', 'largeType', 'reduce', 'theme', 'themeMode', 'dayTheme', 'fahrenheit'])
        s[k] = prev.s[k];
      const nav = (page, tab = page) => {
        ui.tab = tab;
        ui.page = page;
        if (page !== tab) ui.trail = [[tab, 0]];
      };
      setPath('?try=' + encodeURIComponent(phone));
      if (phone === 'nap' || phone === 'schedule' || phone.startsWith('alarm-')) s.now = s.seenAt = 840;
      if (phone === 'nap') {
        begin(napPlan());
        stepClock(11);
        handlers.stage('1');
      }
      if (phone === 'schedule') openPage('ticket');
      if (phone === 'recap') openPage('recap');
      if (['remote', 'heat', 'bedside', 'preset', 'custom'].includes(phone)) nav('remote');
      if (phone === 'preset') {
        openPage('presets');
        handlers.turboExample();
      }
      if (phone === 'custom') handlers.timer();
      if (phone === 'heat') startMode(ph('heat', 35, 40, 30), 'Heat example');
      if (phone === 'lakes') nav('lakeGallery', 'tonight');
      if (phone === 'bedside') {
        startMode(ph('cool', 22, 40, 90), 'Cool');
        handlers.bedside();
      }
      if (['live', 'lost', 'running'].includes(phone)) {
        const programme = draftPlan();
        begin(programme);
        if (phone === 'live') {
          const stage = programme.stages.find(x => x.mode === 'heat');
          if (stage) {
            stepClock(stage.at - s.now);
            handlers.stage(String(stage.index));
          }
        } else if (phone === 'lost') handlers.disconnect();
      }
      if (phone.startsWith('alarm-')) {
        const [, minute, kind] = phone.split('-');
        s.alarm = minute === 'none' ? null : tod(s.now + Number(minute));
        s.nap.kind = 'alarm';
        if (kind === 'running' && s.alarm != null) begin(napPlan());
        else if (kind === 'card' && s.alarm != null)
          requestAnimationFrame(() =>
            by('view').querySelector('[data-act="napEdit"]')?.closest('section, .card')?.scrollIntoView({
              block: 'center',
            })
          );
        else startEditingNap();
      }
      if (!ui.modal) ui.scrollPage = 0;
    }
    function startRoute() {
      const query = new URLSearchParams(location.search),
        [oldTab, subpage] = location.hash.slice(1).split('/'),
        tab = query.get('app') || oldTab;
      const sample = query.get('try'),
        nap = query.get('nap'),
        view = query.get('view');
      if (
        examples.some(([key]) => key === sample) ||
        ['preset', 'custom', 'heat', 'lakes', 'lost', 'running'].includes(sample) ||
        /^alarm-(5|20|30|90|none)-(card|running|edit)$/.test(sample)
      )
        return startExample(sample);
      if (['5', '20', '30', '90', 'none'].includes(nap))
        return startExample('alarm-' + nap + '-' + (['running', 'card'].includes(view) ? view : 'edit'));
      if (query.get('case') === 'heat') return startExample('live');
      if (query.get('case') === 'lost') return startExample('lost');
      if (query.has('presets')) return startExample('preset');
      if (query.get('custom') === 'open') return startExample('custom');
      if (tabs.some(([name]) => name === tab)) ui.tab = ui.page = tab;
      const bookmarks = {
        device: 'device',
        appearance: 'appearance',
        notifications: 'notifications',
        nightwake: 'nightSettings',
        sleep: 'sleep',
        health: 'sleep',
        permissions: 'permissions',
        backups: 'backup',
        about: 'about',
      };
      if ((tab === 'settings' || (tab === 'tonight' && subpage === 'sleep')) && Object.hasOwn(bookmarks, subpage))
        openPage(bookmarks[subpage]);
      if (ui.page === 'tonight' && /^[1-9]\d?$/.test(query.get('step') || ''))
        chooseStep(Number(query.get('step')) - 1);
    }
    function returnTrial() {
      cancelFan();
      if (!trial) return;
      if (queue) abandon('Example closed.');
      closeSheet();
      playing = false;
      stageUndo = trial.saved.undo || null;
      ({ s, ui, serial, backupData, partialData } = trial.saved);
      trial = null;
      setPath('?app=' + ui.tab);
      tip('Back to your night');
    }
    function drawRails() {
      const d = by('desk'),
        g = by('deskguide');
      if (innerWidth < 730 || innerHeight < 550) {
        d.innerHTML = '';
        g.innerHTML = '';
        return;
      }
      const old = g.querySelector('.guidelist')?.scrollTop || 0;
      if (innerWidth >= 1060)
        d.innerHTML =
          '<div class="rail"><div class="railtitle"><div class="brand row"><i class="mark">' +
          icon('moon') +
          '</i>Nocturne</div>' +
          pill('Preview') +
          '</div></div><div class="previewControls"><div class="between">' +
          pill('Demo clock') +
          pill(shortDay(s.now), 'accent') +
          '</div><div class="number">' +
          hm(s.now) +
          '</div>' +
          clockBtns() +
          info('One minute per second on Play.') +
          '</div><div class="rail stack railbox">' +
          pill('BedJet 3 · ' + esc(device().name)) +
          '<h3>' +
          (reporting() ? level(actual()) : online() ? 'Waiting for a reading' : 'Disconnected') +
          '</h3>' +
          btns(
            btn('alarmSheet', 'Alarm ' + (s.alarm != null ? exactPhoneTime() : 'off'), 'outline'),
            btn('report', 'Report', 'outline')
          ) +
          '</div><div class="rail stack railbox">' +
          pill('Recent activity') +
          (s.log.length
            ? s.log
                .slice(0, 3)
                .map(x => '<div class="event"><i>' + hm(x.t) + '</i>' + esc(x.message) + '</div>')
                .join('')
            : info('Start a night or tap a mode to see the simulated commands here.')) +
          btn('activity', 'Command log', 'tiny') +
          '</div><div class="railbottom">' +
          info('Sample data only · No hardware access') +
          btn('resetPrompt', trial ? 'Reset example' : 'Reset preview', 'tiny') +
          '</div>';
      panelHTML(
        g,
        '<div class="guideHeading stack rail"><h2>Try Nocturne</h2>' +
          info('Use a simulated BedJet. Your changes stay in this browser.') +
          (trial ? btn('returnTrial', 'Return to my night', 'soft full') : '') +
          '</div><div class="guidelist">' +
          exampleList() +
          '</div>',
        'samples'
      );
      g.querySelector('.guidelist').scrollTop = old;
    }
    Object.assign(sheetMap, {
      examples: () => ['Try a sample', info('These examples are separate from your saved demo night.') + exampleList()],
      clock: clockPanel,
      reset: () =>
        trial
          ? [
              'Reset this example?',
              info('Your demo night will stay saved.') +
                btn('resetYes', 'Restart example', 'solid full') +
                btn('close', 'Keep my changes', 'outline full'),
            ]
          : [
              'Reset the demo?',
              info(
                'Clear the sample settings, records and saved copies in this browser. This leaves the Android app untouched.'
              ) +
                btn('resetYes', 'Reset demo', 'danger full') +
                btn('close', 'Keep my changes', 'outline full'),
            ],
    });
    Object.assign(handlers, {
      examples() {
        show('examples');
      },
      example: startExample,
      returnTrial,
      clock() {
        show('clock');
      },
      advance(key) {
        if (queue)
          if (queue.intent) {
            const x = queue;
            releaseQueue(x.tap + 2000);
          } else releaseQueue();
        const n =
          {
            next: nextEvent(),
            output: nextOutputTime() - s.now,
            last: active()?.until - s.now - 1,
            wake: s.run?.wake - s.now,
            end: s.run?.end - s.now,
          }[key] ?? +key;
        if (Number.isFinite(n)) stepClock(n);
        closeSheet();
        if (ui.page === 'tonight' && !s.manual) {
          by('toast').textContent = '';
          return;
        }
        tip(dh(s.now) + ' · ' + (online() ? level(actual()) : 'Connection lost'), true);
      },
      play() {
        playing = !playing;
        ui.hiddenClock = false;
        closeSheet();
        tip(playing ? 'Demo playing · 1 min per second' : 'Clock paused');
      },
      resetPrompt() {
        show('reset');
      },
      resetYes() {
        if (trial) {
          startExample(trial.phone);
          return;
        }
        if (newerLocal(true))
          return showError('The saved night changed in another tab. Open the saved night before resetting.');
        if (queue) abandon('Reset.');
        cancelFan();
        trial = null;
        closeSheet();
        restoreDefaults();
        ui = newUI();
        playing = false;
        ui.scrollPage = 0;
        tip('Preview reset');
      },
    });
    // === Drag, reorder and quick actions ===
    function stepList(k) {
      return k === 'steps' ? ui.preset.steps : k === 'napSteps' ? ui.nap.steps : ui.editor[k];
    }
    function tidyNap(k) {
      if (k === 'napSteps') syncNapDraft(true);
    }
    function arrange(group, from, to) {
      const list = group === 'profiles' ? s.profiles : group === 'widget' ? s.widgetButtons : s.order;
      if (from === to || from < 0 || to < 0 || to >= list.length) return;
      list.splice(to, 0, list.splice(from, 1)[0]);
    }
    function reviseProfile(next) {
      let i = s.profiles.findIndex(p => p.id === next.id);
      if (i < 0) {
        s.profiles.push(next);
        return;
      }
      const p = s.profiles[i];
      if (p.id === chosen().id) s.edits = matchedEdits(p, next, s.edits);
      s.profiles[i] = next;
    }
    Object.assign(handlers, {
      moveProfile(id, dir) {
        let i = s.profiles.indexOf(findProfile(id));
        arrange('profiles', i, i + +dir);
        closeSheet();
      },
      restoreBuiltins(id) {
        show('confirmBuiltins', {
          id,
        });
      },
      yesBuiltins() {
        for (const p of baseProfiles())
          if (!ui.form.id || ui.form.id === p.id) {
            p.star = findProfile(p.id)?.star ?? p.star;
            reviseProfile(p);
          }
        closeSheet();
        tip('Built-in settings restored for future nights');
      },
      offerCool() {
        for (const p of s.profiles.slice())
          if (ui.cooldown[p.id])
            reviseProfile({
              ...p,
              after: [ph('cool', 22, 30, 10)],
            });
        s.cooldownSeen = true;
        tip('Cooldown saved for future nights');
      },
      dismissCool() {
        s.cooldownSeen = true;
        tip('No changes to profiles');
      },
    });
    sheetMap.confirmBuiltins = f => [
      'Reset ' + (f.id ? esc(findProfile(f.id).name) : 'the built-in profiles') + '?',
      note(
        'Future nights only',
        f.id
          ? esc(impact(findProfile(f.id)))
          : 'Replace settings on all five built-in profiles and restore any missing ones. Custom profiles and evening assignments are kept.',
        'warn'
      ) +
        info('This keeps any running programme. One-night changes that no longer fit are cleared.') +
        btn('yesBuiltins', 'Restore defaults', 'solid full') +
        btn('close', 'Cancel', 'ghost full'),
    ];
    let sorting = null,
      ignoreHandle = false;
    document.addEventListener('pointerdown', e => {
      const button = e.target.closest('[data-handle]'),
        row = button?.closest('[data-order]');
      if (!row || e.button !== 0) return;
      ignoreHandle = false;
      sorting = {
        button,
        row,
        group: row.dataset.order,
        key: row.dataset.key,
        y: e.clientY,
        ptr: e.pointerId,
      };
      button.setPointerCapture(e.pointerId);
    });
    document.addEventListener('pointermove', e => {
      if (!sorting || e.pointerId !== sorting.ptr || (Math.abs(e.clientY - sorting.y) < 5 && !sorting.moved)) return;
      const h = sorting,
        c = by('view'),
        box = c.getBoundingClientRect();
      h.moved = true;
      h.row.classList.add('moving');
      if (e.clientY < box.top + 46) c.scrollTop -= 14;
      if (e.clientY > box.bottom - 46) c.scrollTop += 14;
      const y = Math.min(Math.max(e.clientY, box.top + 1), box.bottom - 1),
        row = document.elementFromPoint(e.clientX, y)?.closest('[data-order]');
      h.dest?.classList.remove('dropHere');
      h.dest = null;
      if (row && row.dataset.order === h.group && row !== h.row) {
        row.classList.add('dropHere');
        h.dest = row;
      }
    });
    function endSort(e) {
      if (!sorting || sorting.ptr !== e.pointerId) return;
      const h = sorting;
      sorting = null;
      h.dest?.classList.remove('dropHere');
      h.row.classList.remove('moving');
      if (!h.moved) return;
      ignoreHandle = true;
      if (h.dest && e.type === 'pointerup') {
        const keys =
          h.group === 'profiles' ? s.profiles.map(p => p.id) : h.group === 'widget' ? s.widgetButtons : s.order;
        arrange(h.group, keys.indexOf(h.key), keys.indexOf(h.dest.dataset.key));
        render();
      }
    }
    document.addEventListener('pointerup', endSort);
    document.addEventListener('pointercancel', endSort);
    document.addEventListener(
      'click',
      e => {
        if (ignoreHandle && e.target.closest('[data-handle]') && e.detail) {
          ignoreHandle = false;
          e.stopImmediatePropagation();
        }
      },
      true
    );
    let previousPaint = {};
    const easeFast = 'cubic-bezier(.2,.75,.25,1)';
    function finishPaint() {
      const prev = previousPaint,
        now = (previousPaint = {
          owner: s,
          tab: ui.tab,
          editor: ui.stepKey ?? null,
          page: ui.page,
          stage: ui.page === 'tonight' ? ui.focus : null,
          modal: ui.modal,
          unit: s.run?.id,
          step: active()?.index,
        });
      motionPaint(prev, now);
      if (!prev.page || noEffects()) return;
      const tween = (el, keyframes, ms) =>
        el?.animate(keyframes, {
          duration: ms,
          easing: easeFast,
        });
      if (prev.tab !== ui.tab && prev.owner === s) moveTabInk(prev.tab);
      if (now.page === 'tonight' && now.editor != null && prev.page === now.page && prev.editor == null)
        tween(
          by('stepEditor'),
          [
            {
              opacity: 0.78,
            },
            {
              opacity: 1,
            },
          ],
          85
        );
      if (now.unit && prev.unit === now.unit && now.step !== prev.step)
        tween(
          document.querySelector('#view .live em'),
          [
            {
              transform: 'translateX(-50%) scale(.82)',
              opacity: 0.6,
            },
            {
              transform: 'translateX(-50%) scale(1)',
              opacity: 1,
            },
          ],
          120
        );
      if (prev.page !== ui.page)
        tween(
          by('view'),
          [
            {
              opacity: 0.88,
            },
            {
              opacity: 1,
            },
          ],
          90
        );
    }
    const boostText = n => 'Turbo 10 min' + (n > 10 ? ' · Heat ' + duration(n - 10) : '');
    function boostPlan() {
      const p = s.run?.profile || chosen(),
        f = p.max,
        steps = [ph('turbo', 43, f, 10)];
      if (s.boost > 10) steps.push(ph('heat', Math.min(40, p.tmax), f, s.boost - 10));
      const plan = presetPlan({
        name: 'Boost',
        steps,
      });
      if (p.tmax < 43 || (s.boost > 10 && p.tmin > 40))
        plan.error = 'Boost is outside ' + p.name + '’s temperature limits.';
      return plan;
    }
    function sequenceView(f) {
      const p = f.plan,
        canReturn = p.isBoost && s.run?.type === 'night',
        why = canReturn ? temporaryIssue(s.run, p.end - s.now, p.stages.length) : '';
      return [
        'Replace this run?',
        note(
          'Start ' + esc(p.name) + '?',
          esc(s.run?.name || names[s.manual?.mode] || 'Current programme') + ' will end. There is no automatic return.',
          'warn'
        ) +
          (canReturn && why
            ? note('No temporary return available', why, 'warn')
            : canReturn
              ? btn('temporaryBoost', 'Boost then resume at ' + hm(p.end), 'solid full')
              : '') +
          btn(
            'sequenceYes',
            'End run and start ' + (p.type === 'nap' ? 'nap' : p.type === 'night' ? 'night' : 'sequence'),
            'dangerfill full'
          ) +
          btn('close', 'Keep running', 'ghost full'),
      ];
    }
    function actionEditor(f) {
      const x = f.x,
        k = x.mode,
        cap = maxTime(k, x.t, x.f);
      if (!f.wake && f.follow)
        return [names[k] + ' quick default', quickLink(f) + btn('saveAction', 'Save linked settings', 'solid full')];
      return [
        f.wake ? wakeLabels[f.key] : names[k] + ' quick default',
        (f.wake
          ? select(
              'wakeMode',
              'Mode',
              k,
              modeOpts(false).filter(([m]) => m !== 'turbo')
            ) +
            metric(
              'Button label',
              wakeActionText(f.key, {
                ...s.wakePresets,
                [f.key]: x,
              })
            )
          : quickLink(f)) +
          (k === 'turbo'
            ? metric('Fixed temperature', temp(43))
            : range('f.x.t', 'Temperature', x.t, ...temps[k], 0.5, 'temp', k)) +
          range('f.x.f', 'Fan speed', x.f, 5, 100, 5, '%', k) +
          range('f.x.d', 'Run time', x.d, 1, cap, 1, 'min') +
          durationInput('f.x.d', x.d, cap) +
          choose(
            'f.x.d',
            x.d,
            [5, 10, 15, 30, 60, 90, 120, cap]
              .filter((v, i, xs) => v <= cap && i === xs.indexOf(v))
              .map(v => [v, v === cap ? 'Max' : v + 'm']),
            'chips'
          ) +
          info(
            f.wake
              ? f.key.startsWith('extend')
                ? quickImpact(f)
                : 'Only the wake action changes.'
              : 'Used by quick actions and units without remembered settings. Your unsent draft stays separate.'
          ) +
          btn('saveAction', 'Save settings', 'solid full', offIf(x.d > cap)) +
          btn('defaultAction', 'Reset to default', 'ghost full'),
      ];
    }
    Object.assign(sheetMap, {
      actionEditor,
      boostDetails: () => {
        const p = boostPlan();
        return [
          'Boost',
          p.error
            ? note('Unavailable', esc(p.error), 'warn')
            : strip(p.stages) +
              p.stages.map(x => metric(duration(x.d), level(x))).join('') +
              info(
                'Finishes at ' + hm(p.end) + '.' + (s.run ? ' Check the current programme before replacing it.' : '')
              ) +
              btn('boostStart', 'Start Boost', 'solid full', offIf(!online() || queue)) +
              btn('boostEdit', 'Edit Boost', 'outline full'),
        ];
      },
      boostEdit: f => [
        'Edit Boost',
        note(boostText(f.n), 'Turbo runs for ten minutes. Any remaining time uses Heat.') +
          range('f.n', 'Total time', f.n, 10, 30, 1, 'min', 'turbo') +
          choose(
            'f.n',
            f.n,
            [10, 15, 20, 25, 30].map(n => [n, n + 'm']),
            'chips'
          ) +
          btn('boostSave', 'Save Boost', 'solid full'),
      ],
    });
    Object.assign(handlers, {
      boostEdit() {
        show('boostEdit', {
          n: s.boost,
        });
      },
      boostSave() {
        s.boost = ui.form.n;
        closeSheet();
        savedSetting('Boost updated', 'boost', 'boostEdit');
      },
      boostStart() {
        const p = boostPlan();
        p.isBoost = true;
        requestSequence(p);
      },
      temporaryBoost() {
        const f = ui.form,
          p = f.plan,
          r = s.run;
        if (
          !p.isBoost ||
          !r ||
          r.id !== f.owner ||
          r.untracked ||
          p.end >= r.end ||
          s.session !== f.session ||
          !online() ||
          s.now !== p.start
        )
          return showError('Review the programme again.');
        if (tryTemporary(r, p.stages)) goTab('tonight');
      },
      quickEdit(k) {
        show('actionEditor', {
          x: copy(s.quick[k]),
          key: k,
          follow: s.linkedQuick?.includes(k) === true,
        });
      },
      defaultAction() {
        const f = ui.form;
        f.x = copy((f.wake ? wakeDefaults() : defaults)[f.key]);
      },
      saveAction() {
        const f = ui.form,
          { x, key } = f;
        if (x.d < 1 || x.d > maxTime(x.mode, x.t, x.f)) return showError('Choose a valid duration.');
        updateQuickSources(key, x, f.wake, !!f.follow);
        closeSheet();
        savedSetting('Saved for future actions', 'quickEdit:' + key);
      },
      forgetMode() {
        const k = ui.form.x.mode;
        writeMemory(device(), s.quick[k], []);
        closeSheet();
        tip('Using ' + names[k] + ' quick default');
      },
      turboExample() {
        ui.presetIndex = -1;
        ui.preset = {
          name: 'Turbo then cool',
          steps: [copy(defaults.turbo), ph('cool', 22, 40, 30)],
        };
        changePage('presetEditor');
      },
    });
    fields.wakeMode = mode => {
      if (!ui.form.wake || !['cool', 'heat', 'long_heat', 'dry'].includes(mode)) return;
      const x = ui.form.x;
      x.mode = mode;
      x.t = clamp(x.t, ...temps[mode]);
      x.d = Math.min(x.d, maxTime(mode, x.t, x.f));
    };
    let holdTarget = null;
    function clearHold() {
      if (holdTarget) {
        clearTimeout(holdTarget.timer);
        holdTarget = null;
      }
    }
    document.addEventListener('pointerdown', e => {
      const b = e.target.closest('[data-hold]');
      if (!b || b.disabled || e.button !== 0) return;
      clearHold();
      holdTarget = {
        x: e.clientX,
        y: e.clientY,
        timer: setTimeout(() => {
          if (b.isConnected) {
            clearHold();
            act(b.dataset.hold);
          }
        }, 470),
      };
    });
    document.addEventListener('pointermove', e => {
      if (holdTarget && Math.hypot(e.clientX - holdTarget.x, e.clientY - holdTarget.y) > 8) clearHold();
    });
    document.addEventListener('pointerup', clearHold);
    document.addEventListener('pointercancel', clearHold);
    document.addEventListener('contextmenu', e => {
      if (e.target.closest('[data-hold]')) e.preventDefault();
    });
    // === Setup ===
    const settingsGroup = (title, body) =>
      '<section class="settingsGroup"><h2>' + title + '</h2>' + card('', body) + '</section>';
    const permissionCount = () => [s.nearby && s.bluetooth, s.notifications, s.exact, s.battery].filter(Boolean).length;
    const alarmSources = [
      ['google', 'Google Clock'],
      ['samsung', 'Samsung Clock'],
      ['third', 'Another clock app'],
      ['calendar', 'Calendar reminder'],
      ['unknown', 'Unnamed app'],
    ];
    const sourceName = () =>
      s.alarm == null
        ? 'No phone alarm'
        : !s.alarmAccess
          ? 'Alarm access off'
          : alarmSources.find(x => x[0] === s.alarmSource)?.[1] || 'Clock';
    fields.themeMode = k => {
      s.themeMode = k;
      s.autoTheme = k === 'scheduled';
    };
    fields.unitLights = v => {
      if (online()) {
        device().lights = v;
        log('Lights ' + (v ? 'on' : 'off'));
      }
    };
    fields.unitBeeps = v => {
      if (online()) {
        device().beeps = v;
        log('Beeps ' + (v ? 'on' : 'off'));
      }
    };
    for (const key of ['nearby', 'bluetooth'])
      fields['s.' + key] = v => {
        s[key] = v;
        if (!v && online()) connection('lost');
      };
    for (const key of ['s.notifications', 's.alarmAccess'])
      fields[key] = v => {
        s[key.slice(2)] = v;
        if (key === 's.notifications' && !v) {
          s.wakePrompt = null;
          s.reminded = false;
          s.startPrompt = null;
        }
      };
    matchMedia('(prefers-color-scheme: light)').addEventListener?.('change', () => {
      if (s.themeMode === 'system') applyTheme();
    });
    function permissionsPage() {
      return (
        top('Permissions') +
        info('Simulated switches only. This site does not request Android permissions.') +
        jump('page:setup', 'list', 'Setup checklist', permissionCount() + ' of 4 allowed') +
        card(
          'Phone setup',
          toggle('s.bluetooth', 'Bluetooth', s.bluetooth, 'Switching off disconnects the sample unit.') +
            toggle('s.nearby', 'Nearby devices', s.nearby, 'Find a BedJet and send commands.') +
            toggle('s.notifications', 'Notifications', s.notifications, 'Receive wake actions and reminders.') +
            toggle('s.exact', 'Alarms & reminders', s.exact, 'Allow precise wake notifications in the Android app.') +
            toggle(
              's.battery',
              'Unrestricted battery',
              s.battery,
              'Android power saving can delay reminders and checks.'
            )
        ) +
        card(
          'Other settings',
          toggle('s.alarmAccess', 'Read sample alarms', s.alarmAccess) +
            toggle('s.health', 'Show sample sleep', s.health) +
            toggle('s.charged', 'Phone charging', s.charged)
        ) +
        card(
          'Choose your BedJet 3',
          metric(esc(device().name), online() ? 'Connected' : 'Disconnected') +
            btns(
              btn(online() ? 'disconnect' : 'connect', online() ? 'Lose connection' : 'Reconnect', 'outline'),
              btn('pairUnit', 'Choose unit', 'outline', offIf(!!(s.run || s.manual || queue)))
            )
        )
      );
    }
    function setupPage() {
      const busy = !!(s.run || s.manual || queue);
      return (
        top('First night setup') +
        card(
          'Set up Nocturne',
          info('Choose a simulated BedJet or plan your nights first. You can return here at any time.') +
            btn('pairUnit', 'Connect a BedJet', 'solid full', offIf(busy)) +
            btn('setupDemo', 'Try demo', 'outline full') +
            btn('planFirst', 'Plan my nights first', 'ghost full')
        ) +
        card(
          'Coming from another install?',
          info(
            'Try restoring your preview profiles and settings. Start fresh opens the checklist and keeps this demo’s saved data.'
          ) + btns(btn('page:restore', 'Restore from backup', 'outline'), btn('startFresh', 'Start fresh', 'ghost'))
        ) +
        card(
          'Setup checklist',
          jump('page:permissions', 'shield', 'Phone permissions', permissionCount() + ' of 4 allowed') +
            jump(
              'page:device',
              'bt',
              'BedJet 3',
              esc(device().name) + ' · ' + (online() ? 'Connected' : 'Not connected')
            ) +
            jump('page:week', 'list', 'Choose a weekly profile', esc(chosen().name)) +
            jump('page:nightSettings', 'alarm', 'Review wake time', hm(draftPlan().wake) + ' · ' + sourceName()) +
            jump(
              'equipment',
              'remote',
              'Test sleep and wake',
              s.fanCheck ? 'Five-minute check completed' : 'Preview the five-minute test'
            ) +
            btn('doneSetup', 'Finish setup', 'solid full')
        )
      );
    }
    Object.assign(sheetMap, {
      noBluetooth: () => [
        'Connection unavailable',
        note('Check Bluetooth and Nearby devices', 'Both need to be enabled in the simulation.', 'warn') +
          btn('page:permissions', 'Open permissions', 'solid full'),
      ],
      pairUnit: () => [
        'Choose a BedJet',
        info('Sample units only. No Bluetooth scan takes place.') +
          s.devices
            .map((d, i) =>
              jump(
                'pairSelected:' + i,
                'bt',
                esc(d.name),
                i === s.device && online() ? 'Connected' : d.known ? 'Available' : 'Pair sample unit'
              )
            )
            .join(''),
      ],
      forgetUnit: () => [
        'Forget this BedJet?',
        note(
          esc(device().name),
          'Disconnect the sample unit and stop automatic starts for it. The profiles and original slots will be kept.',
          'warn'
        ) +
          btn('forgetYes', 'Forget sample unit', 'danger full') +
          btn('close', 'Keep this unit', 'ghost full'),
      ],
      equipment: () => {
        let p = equipmentPlan();
        return [
          'Test sleep and wake',
          note('Five-minute test', 'Simulated only. This check stays out of sleep history and exports.') +
            strip(p.stages) +
            p.stages.map(x => metric(hm(x.at) + ' · ' + x.d + 'm', level(x))).join('') +
            metric('Off at', hm(p.end)) +
            btn('runEquipment', 'Start test', 'solid full', offIf(!online() || !!queue)),
        ];
      },
    });
    Object.assign(handlers, {
      pairUnit() {
        if (s.run || s.manual || queue) return tip('Finish the current run first.');
        show(s.bluetooth && s.nearby ? 'pairUnit' : 'noBluetooth');
      },
      pairSelected(i) {
        if (s.run || s.manual || queue || !s.bluetooth || !s.nearby) return showError('Review the connection first.');
        s.devices[i].known = true;
        fields.deviceSwitch(+i);
        closeSheet();
        tip('Connected to ' + device().name);
      },
      forgetUnit() {
        show('forgetUnit');
      },
      forgetYes() {
        if (s.run || s.manual || queue) return showError('Finish the active run first.');
        device().known = false;
        if (s.auto.device === s.device) s.auto.enabled = false;
        connection('released');
        closeSheet();
        tip('Sample unit forgotten');
      },
      setupDemo() {
        goTab('tonight');
        if (!online()) handlers.connect();
      },
      planFirst() {
        goTab('profiles');
      },
      startFresh() {
        ui.scrollPage = by('view').scrollHeight;
        tip('Choose the settings for your first night');
      },
      doneSetup() {
        s.setupDone = true;
        goTab('tonight');
        tip('Your demo night is ready');
      },
      equipment() {
        show('equipment');
      },
      runEquipment() {
        requestSequence(equipmentPlan());
      },
    });
    const alarmRuleName = () =>
      s.alarmRule === 'clock'
        ? 'Any clock app'
        : s.alarmRule === 'none'
          ? 'No alarms'
          : alarmSources.find(x => x[0] === s.singleClock)?.[1];
    function canAskAlarm() {
      const r = wakeRule(),
        delta = s.alarm == null ? 0 : nextAt(s.now, s.alarm) - s.now;
      return (
        s.alarmAccess &&
        s.alarmRule !== 'none' &&
        s.unnamed === 'ask' &&
        s.alarmSource === 'unknown' &&
        s.wakeOverride == null &&
        delta >= 60 &&
        delta <= 1080 &&
        s.ignoredAlarm !== s.alarm &&
        followsAlarm(chosen()) &&
        (r.range[0] <= r.range[1]
          ? s.alarm >= r.range[0] && s.alarm <= r.range[1]
          : s.alarm >= r.range[0] || s.alarm <= r.range[1]) &&
        (!r.global || day(s.now + delta) === wakingDay(s.now))
      );
    }
    function sampleAlarm(f) {
      const r = s.run?.rule || wakeRule(),
        ok = f.enabled && wakeAccepted(f.time, s.run?.start ?? s.now, r, f.source);
      const q = alarmProposal(f),
        change = q.change;
      return [
        'Sample phone alarm',
        toggle('f.enabled', 'Alarm available', f.enabled, 'This affects the simulation only.') +
          (f.enabled
            ? select('f.source', 'Set by', f.source, alarmSources) +
              timeField('f.time', 'Alarm time', f.time) +
              secondControls(f, q) +
              choose(
                'f.time',
                f.time,
                [
                  [330, '05:30'],
                  [390, '06:30'],
                  [420, '07:00'],
                  [450, '07:30'],
                ],
                'chips'
              )
            : '') +
          info(
            (r.guarded ? 'Eligible window · ' + r.range.map(hm).join('–') : 'Normal night · 1 to 18 hours') +
              ' · ' +
              esc(alarmRuleName())
          ) +
          (s.run?.locked
            ? note('Wake stays at ' + hm(s.run.wake), 'Wake protection is on.')
            : ok
              ? change.after?.error || change.held
                ? ''
                : note('Eligible alarm · ' + hm(f.time), 'The usual timing checks still apply.', 'ok')
              : info('This alarm cannot automatically set a normal night’s wake time.')) +
          alarmProjection(f, change) +
          btn('saveAlarm', 'Apply sample alarm', 'solid full', offIf(!!q.block)),
      ];
    }
    function confirmedPlan(until) {
      const p = chosen();
      return {
        ...prepareNight(p, s.now, nextAt(s.now, until), s.edits, pendingLimit(p)),
        source: 'Confirmed time',
        locked: true,
        follow: false,
        rule: wakeRule(),
      };
    }
    function confirmWakeView(f) {
      const p = confirmedPlan(f.until),
        skip = nextSilent(p);
      return [
        'Confirm wake time',
        note('No eligible alarm', 'Choose a time for this night only. Wake will stay locked after starting.') +
          timeField('f.until', 'Wake at', f.until) +
          (p.error
            ? note('Review the timing', esc(p.error), 'warn')
            : (skip ? metric('0% fan', hm(skip.at) + '–' + hm(skip.until)) : '') + metric('Planned Off', hm(p.end))) +
          btn('confirmWake', 'Start with ' + hm(f.until), 'solid full', offIf(!!p.error)) +
          btn('close', 'Keep planning', 'ghost full'),
      ];
    }
    function protectionPage() {
      const r = wakeRule(),
        valid = validWakeRule({
          low: s.guard[0],
          high: s.guard[1],
          usual: s.guardUsual,
        });
      return (
        top('Wake protection') +
        card(
          '',
          toggle(
            's.guardOn',
            'Use wake protection',
            s.guardOn,
            'Only follow eligible alarms on the waking day. Confirm a missing wake time and lock it when you start.'
          ) +
            (s.guardOn
              ? info('Changes affect new nights. Auto-start uses the fallback you select.')
              : info('Each profile controls its own alarm rule.'))
        ) +
        (s.guardOn
          ? card(
              'Usual window',
              timeField('s.guardUsual', 'Usual wake', s.guardUsual) +
                timeField('s.guard.0', 'Earliest wake', s.guard[0]) +
                timeField('s.guard.1', 'Latest wake', s.guard[1]) +
                (!valid
                  ? note(
                      'Protection inactive',
                      'Put your usual time inside the window, with the earlier time first.',
                      'warn'
                    )
                  : '') +
                (s.window ? note('Tonight only', s.window.map(hm).join('–')) : '') +
                btn('setNight', 'Set tonight', 'outline full', offIf(!!s.run))
            ) +
            card(
              'By waking day',
              info('For a Thursday night, set Friday’s times.') +
                days
                  .map((name, i) => {
                    const row = s.wakeRules[i];
                    return jump(
                      'wakeDay:' + i,
                      'alarm',
                      name + (i === r.key ? ' · next' : ''),
                      row ? hm(row.usual) + ' · ' + hm(row.low) + '–' + hm(row.high) : 'Usual window'
                    );
                  })
                  .join('')
            )
          : '') +
        jump('page:nightSettings', 'alarm', 'Wake & reminders', esc(alarmRuleName()))
      );
    }
    function customStartSheet(f) {
      const a = ui.auto,
        n = f.weekday,
        entry = a.perDay?.[n],
        fixed = a.rule === 'fixed';
      return [
        'Start times by day',
        '<div class="week">' +
          days
            .map((d, i) =>
              btn(
                'chooseStartDay:' + i,
                d.slice(0, 2),
                'daybtn ' + (i === n ? 'picked' : ''),
                'aria-label="' + d + '" aria-pressed="' + (i === n) + '" ' + offIf(!a.days.includes(i))
              )
            )
            .join('') +
          '</div>' +
          heading(days[n]) +
          toggle(
            'customTime',
            'Use a custom time',
            !!entry,
            fixed ? 'This rule uses the local start date.' : 'This rule uses the night before wake.'
          ) +
          (entry
            ? fixed
              ? timeField('dayAt', 'Start at', entry.at)
              : range('dayBefore', 'Before wake', entry.before, 60, 1080, 30, 'min')
            : metric('Usual start', fixed ? hm(a.at) : duration(a.before) + ' before wake')) +
          btn('close', 'Done', 'solid full') +
          info('Save Auto-start to apply your changes.'),
      ];
    }
    Object.assign(screenMap, {
      protection: protectionPage,
    });
    Object.assign(sheetMap, {
      alarmApps: () => [
        'Alarms from',
        select('s.alarmRule', 'Alarm apps', s.alarmRule, [
          ['clock', 'Any clock app'],
          ['one', 'One clock app'],
          ['none', 'No alarms'],
        ]) +
          (s.alarmRule === 'one' ? select('s.singleClock', 'Clock app', s.singleClock, alarmSources.slice(0, 3)) : '') +
          (s.alarmRule === 'none'
            ? info('Use the profile wake or a time set for tonight.')
            : select('s.unnamed', 'Unnamed alarms', s.unnamed, [
                ['ask', 'Ask each night'],
                ['always', 'Always use'],
                ['ignore', 'Ignore'],
              ]) + info('Calendar events and reminders cannot move a night.')) +
          btn('close', 'Done', 'solid full'),
      ],
      alarmHelp: () => [
        'How alarms are found',
        info(
          'The Android app checks the next phone alarm and which app set it. A normal night can follow an alarm from one to eighteen hours after starting. It may also need to fit the window for the waking day.'
        ) +
          note('Try the sample alarm', 'Choose a clock, a calendar reminder or an unnamed source to compare them.') +
          btn('alarmSheet', 'Try sample alarm', 'outline full'),
      ],
      wakeDay: f => [
        days[f.day] + ' wake',
        timeField('f.usual', 'Usual wake', f.usual) +
          timeField('f.low', 'Earliest', f.low) +
          timeField('f.high', 'Latest', f.high) +
          (!validWakeRule(f)
            ? info('The usual time must be between the two limits. Go from an earlier time to a later time.')
            : '') +
          btn('saveWakeDay', 'Save times', 'solid full', offIf(!validWakeRule(f))) +
          btn('resetWakeDay', 'Use usual window', 'ghost full'),
      ],
      confirmWake: confirmWakeView,
      customStart: customStartSheet,
    });
    Object.assign(handlers, {
      alarmApps() {
        show('alarmApps');
      },
      alarmHelp() {
        show('alarmHelp');
      },
      checkAlarm() {
        tip(moveAlarm(s.alarm));
      },
      acceptUnknown() {
        if (canAskAlarm()) {
          s.wakeOverride = s.alarm;
          s.wakeChoice = 'fixed';
          tip('Using this alarm time for tonight only');
        }
      },
      dismissUnknown() {
        s.ignoredAlarm = s.alarm;
      },
      wakeDay(day) {
        show('wakeDay', {
          day,
          ...(s.wakeRules[day] || {
            usual: s.guardUsual,
            low: s.guard[0],
            high: s.guard[1],
          }),
        });
      },
      saveWakeDay() {
        const { day, usual, low, high } = ui.form;
        if (validWakeRule(ui.form)) {
          s.wakeRules[day] = {
            usual,
            low,
            high,
          };
          closeSheet();
        }
      },
      resetWakeDay() {
        delete s.wakeRules[ui.form.day];
        closeSheet();
      },
      customStart() {
        show('customStart', {
          weekday: ui.auto.days[0] ?? 0,
        });
      },
      chooseStartDay(i) {
        ui.form.weekday = +i;
      },
      confirmWake() {
        requestSequence(confirmedPlan(ui.form.until));
      },
    });
    fields.customTime = v => {
      const a = ui.auto,
        i = ui.form.weekday;
      a.perDay ??= {};
      if (v)
        a.perDay[i] = {
          at: a.at,
          before: a.before,
        };
      else delete a.perDay[i];
    };
    fields.dayAt = v => (ui.auto.perDay[ui.form.weekday].at = v);
    fields.dayBefore = v => (ui.auto.perDay[ui.form.weekday].before = v);
    // === Widgets ===
    function wakeButtonLabel(k, presets = s.wakePresets, keys = s.wakeButtons) {
      const title = wakeActionText(k, presets);
      const clash = k !== 'off' && keys.some(a => a !== k && wakeActionText(a, presets) === title);
      return esc(title) + (clash ? info(temp(presets[k].t) + ' · ' + presets[k].f + '%') : '');
    }
    function wakeCard() {
      const prompt = s.wakePrompt,
        locked = !!prompt.locked;
      if (!s.notifications || (prompt.device != null && prompt.device !== s.device) || s.now >= prompt.at + 60)
        return '';
      const buttons = visibleWakeButtons(locked).filter(k => noticeState(k) !== 'inactive');
      const detail = locked ? 'Details hidden until you unlock.' : esc(prompt.name) + ' · Sample notification';
      return card(
        locked ? 'Wake-up reminder' : 'Wake time · ' + hm(prompt.at),
        info(detail) +
          (buttons.length
            ? btns(
                ...buttons.map(k =>
                  btn(
                    'snooze:' + k,
                    wakeButtonLabel(k, prompt.presets || s.wakePresets, buttons),
                    k === 'off' ? 'danger' : 'soft'
                  )
                )
              )
            : '') +
          (locked ? btn('unlockExample', 'Unlock preview', 'outline full') : '') +
          btn('wakeDone', 'Dismiss', 'ghost full')
      );
    }
    function notifications() {
      return (
        top('Notifications') +
        card(
          'Wake-up notification',
          toggle('s.notifications', 'Show in this demo', s.notifications) +
            info('Choose up to three buttons in order. Tap a selected button to remove it.') +
            '<div class="chips">' +
            Object.keys(wakeLabels)
              .map(k => {
                const pos = s.wakeButtons.indexOf(k);
                return btn(
                  'noticeButton:' + k,
                  (pos < 0 ? '' : pos + 1 + ' · ') + wakeButtonLabel(k),
                  pos >= 0 ? 'picked' : '',
                  'aria-pressed="' + (pos >= 0) + '" ' + offIf(pos < 0 && s.wakeButtons.length >= 3)
                );
              })
              .join('') +
            '</div>' +
            btn('testNotice', 'Try a wake notification', 'outline full', offIf(!s.notifications))
        ) +
        card(
          'Overnight and lock screen',
          toggle(
            's.allowLock',
            'Allow Off from the lock screen',
            s.allowLock,
            'Anyone holding the locked phone can use Off if it is a selected button.'
          ) +
            toggle(
              's.quietStatus',
              'Quiet night status',
              s.quietStatus,
              'Preview a silent status with wake time and a stop control.'
            ) +
            (s.quietStatus && s.notifications
              ? s.run
                ? note(
                    esc(s.run.name),
                    'Wake ' + hm(s.run.wake) + ' · ' + btn('off', 'Stop night', 'tiny', offIf(!online()))
                  )
                : info('Start a programme to see the status here.')
              : '') +
            btn('testNotice:locked', 'Preview locked screen', 'outline full', offIf(!s.notifications))
        ) +
        card(
          'Quick actions',
          jump('page:wakeActions', 'alarm', 'Snooze and Extend', 'Edit time, temperature and fan speed') +
            jump('boostEdit', 'ramp', 'Boost', boostText(s.boost))
        ) +
        card(
          'Notification log',
          s.alerts.length
            ? s.alerts.map(x => metric(dh(x.at), esc(x.label))).join('')
            : info('Notifications shown in the demo appear here.')
        ) +
        jump('page:widgets', 'box', 'Widgets', 'Home-screen controls')
      );
    }
    function wakeActionsPage() {
      return (
        top('Snooze and Extend') +
        card(
          'Wake actions',
          Object.entries(s.wakePresets)
            .map(([k, x]) => jump('wakeEdit:' + k, x.mode, wakeLabels[k], level(x) + ' · ' + duration(x.d)))
            .join('')
        ) +
        btn('resetActions', 'Reset quick controls', 'outline full')
      );
    }
    Object.assign(sheetMap, {
      wakeDrift: ({ k }) => {
        const p = s.wakePrompt;
        if (!p || p.locked || !p.presets?.[k]) return ['Wake action expired', info('Open the current notification.')];
        return [
          'Wake action changed',
          note(
            'Nothing sent',
            'The displayed action and the saved settings differ. Review the new button before using it.',
            'warn'
          ) +
            metric('Shown before', level(p.presets[k]) + ' · ' + duration(p.presets[k].d)) +
            metric('Current setting', level(s.wakePresets[k]) + ' · ' + duration(s.wakePresets[k].d)) +
            btn('refreshWake', 'Refresh notification', 'soft full') +
            btn('close', 'Cancel', 'ghost full'),
        ];
      },
      resetActions: () => [
        'Reset quick controls?',
        note(
          'Restore built-in defaults',
          'Restore the wake buttons, Snooze, Extend, quick modes and Boost. Clear remembered controls on both demo units. Turn off gradual fan changes and lock-screen Off. Keep your saved sequences and current programme.',
          'warn'
        ) +
          btn('resetActionsYes', 'Restore defaults', 'solid full') +
          btn('close', 'Cancel', 'ghost full'),
      ],
    });
    Object.assign(handlers, {
      noticeButton(k) {
        const a = s.wakeButtons;
        if (a.includes(k)) s.wakeButtons = a.filter(x => x !== k);
        else if (a.length < 3) a.push(k);
      },
      testNotice(locked) {
        s.wakePrompt = makeWakePrompt('Wake-up example', s.now, locked === 'locked');
        addAlert('Wake-up example');
        goTab('tonight');
      },
      wakeEdit(k) {
        show('actionEditor', {
          x: copy(s.wakePresets[k]),
          wake: true,
          key: k,
        });
      },
      unlockExample() {
        s.wakePrompt.locked = false;
      },
      wakeDone() {
        s.wakePrompt = null;
      },
      snooze(k) {
        const state = noticeState(k);
        if (state === 'inactive') return tip('This wake action is no longer current.');
        if (state === 'changed')
          return show('wakeDrift', {
            k,
          });
        if (!online()) return tip('Reconnect the BedJet first.');
        if (k === 'off') {
          handlers.off();
          return;
        }
        const p = s.wakePresets[k];
        askMode(p, wakeActionText(k));
        if (!ui.modal) s.wakePrompt = null;
      },
      refreshWake() {
        const p = s.wakePrompt;
        if (ui.modal !== 'wakeDrift' || noticeState(ui.form.k) === 'inactive')
          return showError('This notification expired.');
        p.presets = copy(s.wakePresets);
        p.buttons = [...s.wakeButtons];
        closeSheet();
      },
      resetActions() {
        show('resetActions');
      },
      resetActionsYes() {
        if (changingFan || queue) return tip('Finish the current adjustment first.');
        defaultControls();
        closeSheet();
        tip('Quick controls reset');
      },
    });
    Object.assign(screenMap, {
      notifications,
      wakeActions: wakeActionsPage,
      widgets: widgetPage,
    });
    const presetId = p => 'saved_' + (p.id || digest(p));
    const widgetItems = () => [
      ...['turbo', 'heat', 'long_heat', 'cool', 'dry'].map(k => [k, names[k]]),
      ['boost', 'Boost'],
      ...s.presets.map(p => [presetId(p), p.name]),
      ['tonight', 'Start tonight'],
      ...s.profiles.map(p => ['profile_' + p.id, p.name]),
      ['off', 'Off'],
    ];
    function widgetDisplay(columns, rows, selection, sample) {
      const [c, r] = [columns, rows],
        single = c === 1,
        night = sample === 'night' ? s.run || draftPlan() : sample === 'current' ? s.run : null,
        offline = sample === 'away' || (sample === 'current' && !online());
      const big = c >= 4 && r >= 3,
        six = (big && r >= 4) || (c === 2 && r === 3 && s.widgetSix),
        fan = big && !offline,
        preview = sample !== 'current';
      const n = r === 1 ? 1 : six ? 6 : c >= 4 ? 3 : c >= 3 && r >= 3 ? 3 : 2;
      const custom = s.widgetButtons.filter(k => selection.has(k) && k !== 'off');
      const visible = single ? [s.widgetAction] : [...custom.slice(0, n - 1), 'off'];
      if (!single && n === 3 && big && JSON.stringify(s.widgetButtons) === JSON.stringify(practice().widgetButtons))
        visible[1] = 'long_heat';
      const hidden = single ? [] : custom.filter(x => !visible.includes(x));
      const title = offline
        ? 'Asleep · Tap to reconnect'
        : temp(22.5) +
          (r === 1
            ? ''
            : ' · ' +
              (sample === 'current'
                ? names[actual()?.mode] || 'Off'
                : night
                  ? names[(active(night) || night.stages[0])?.mode] || 'Off'
                  : 'Off') +
              ' · ' +
              esc(device().name));
      let picture = '';
      if (!single && (big || (c >= 2 && r >= 3 && !six)) && !offline) {
        const cur = night ? active(night) || night.stages[0] : null;
        const next = night || preview ? null : widgetPlannedStart();
        const start = next ? 'Next · ' + dh(next.at) : 'Tonight';
        picture = btn(
          'widgetOpen',
          '<div class="full"><div class="between"><b>' +
            esc((night || next?.p || chosen()).name) +
            '</b><span>' +
            (night ? 'Wake ' + dh(night.wake) : start) +
            '</span></div>' +
            (next?.reason ? info('Check before start · ' + esc(next.reason)) : '') +
            (night && cur
              ? info('Planned stage ' + (cur.index + 1) + ' of ' + night.stages.length + ' · ' + slotName(cur)) +
                strip(night.stages)
              : '') +
            '</div>',
          'widgetPlan'
        );
      }
      actual();
      const adjust = delta =>
        btn('widgetFan:' + delta, delta > 0 ? 'Fan +' : 'Fan −', 'soft', offIf(preview || !widgetFanAllowed(delta)));
      const buttons = visible
        .map(k => {
          const label = selection.get(k) || 'Unavailable',
            x = s.quick[k],
            tone = x ? k : k === 'off' ? 'turbo' : '',
            glyph = x ? k : k === 'off' ? 'off' : k === 'boost' ? 'ramp' : 'moon';
          const sub = !offline && r >= 2 && x ? (k === 'turbo' ? duration(x.d) : temp(x.t)) : '';
          return btn(
            'widget:' + k,
            '<div class="full"><div class="between">' + esc(label) + icon(glyph) + '</div>' + info(sub) + '</div>',
            'widgetKey ' + tone,
            offIf(preview || !selection.has(k) || !!queue)
          );
        })
        .join('');
      const cols = single || r === 1 ? 1 : six && c === 2 ? 2 : Math.max(1, Math.min(3, visible.length));
      return (
        '<div class="widgetFrame ' +
        (s.widgetWallpaper ? 'wallpaper' : '') +
        '"><div class="widgetPanel skin-' +
        s.widgetPalette +
        (offline ? ' asleep' : '') +
        (r === 1 && !single ? ' inline' : '') +
        '" style="--wc:' +
        c +
        ';--wr:' +
        r +
        '">' +
        (!single ? btn('widgetOpen', title, 'widgetTop') : '') +
        picture +
        (fan
          ? (night && quietNow(night) && !preview
              ? info('Quiet · ' + night.quietCap + '% max until ' + hm(night.wake))
              : '') + btns(adjust(-5), adjust(5))
          : '') +
        '<div class="widgetKeys" style="--wcells:' +
        cols +
        '">' +
        buttons +
        '</div></div></div>' +
        (hidden.length ? info('Hidden at this size · ' + hidden.map(k => esc(selection.get(k))).join(', ')) : '') +
        (preview
          ? info('Layout sample only. Choose Current to try the controls.')
          : offline
            ? info('Asleep · Tap to reconnect. If a confirmation is needed, tap again once connected.')
            : '')
      );
    }
    function widgetFanAllowed(delta) {
      const x = actual();
      if (!online() || !x || !Object.hasOwn(defaults, x.mode) || x.f + delta > 100 || x.f + delta < 5 || queue)
        return false;
      if (s.run)
        return (
          !editReason(s.run, active()) &&
          x.f + delta >= (s.run.profile?.min || 5) &&
          x.f + delta <= stageFanMax(s.run, x) &&
          x.d <= maxTime(x.mode, x.t, x.f + delta)
        );
      return !!s.manual?.verified;
    }
    function widgetPage() {
      const [c, r] = s.widgetSize.split('x').map(Number),
        choices = new Map(widgetItems()),
        sample = ui.widgetSample || 'current',
        section = ui.widgetTab || 'size',
        single = c === 1;
      const selected = s.widgetButtons,
        display = [...selected, ...[...choices.keys()].filter(k => !selected.includes(k))];
      const list = display
        .map((k, i) => {
          const pos = selected.indexOf(k),
            on = pos >= 0;
          return (
            '<div class="widgetChoice split" ' +
            (on ? 'data-order="widget" data-key="' + esc(k) + '"' : '') +
            '>' +
            btn(
              'chooseWidget:' + k,
              '<span>' + esc(choices.get(k) || 'Unavailable') + '</span>',
              (on ? 'picked' : 'outline') + ' grow',
              'aria-pressed="' + on + '" ' + offIf(k === 'off')
            ) +
            (on
              ? btn('moveWidget:' + k, '⠿', 'handle', 'data-handle aria-label="Move ' + esc(choices.get(k)) + '"')
              : '') +
            '</div>'
          );
        })
        .join('');
      return (
        top('Widgets') +
        toggle('s.widget', 'Show sample controls', s.widget, 'Actions stay in this preview. Nothing is installed.') +
        (s.widget
          ? widgetDisplay(c, r, choices, sample) +
            choose('ui.widgetTab', section, [
              ['size', 'Size'],
              ['buttons', 'Buttons'],
              ['style', 'Style'],
            ]) +
            (section === 'size'
              ? card(
                  'Size',
                  heading('Columns') +
                    choose('widgetCols', c, [1, 2, 3, 4]) +
                    heading('Rows') +
                    choose('widgetRows', r, [1, 2, 3, 4, 5]) +
                    (single
                      ? select('s.widgetAction', 'One-button shortcut', s.widgetAction, [...choices])
                      : choose(
                          'ui.widgetSample',
                          sample,
                          [
                            ['current', 'Current'],
                            ['night', 'Night'],
                            ['away', 'Asleep'],
                          ],
                          'chips'
                        )) +
                    (c === 2 && r === 3 ? toggle('s.widgetSix', 'Six-button layout', s.widgetSix) : '') +
                    toggle('s.widgetWallpaper', 'Show wallpaper', s.widgetWallpaper),
                  info(c + ' × ' + r)
                )
              : section === 'buttons'
                ? card(
                    'Buttons',
                    single
                      ? select('s.widgetAction', 'One-button shortcut', s.widgetAction, [...choices])
                      : info(
                          'Choose and drag controls in order. Off stays available. Tap the handle to move a button one place.'
                        ) + list
                  ) + jump('page:presets', 'list', 'Edit presets')
                : card(
                    'Style',
                    choose('s.widgetPalette', s.widgetPalette, [
                      ['app', 'Follow app'],
                      ['dark', 'Dark'],
                      ['light', 'Light'],
                    ]) +
                      toggle('s.widgetWallpaper', 'Show wallpaper', s.widgetWallpaper) +
                      btn('resetWidgets', 'Reset widget layout', 'outline full')
                  )) +
            card(
              'Shortcuts',
              info('Try a home-screen action or open the Quick Settings status tile.') +
                btns(
                  btn('widget:tonight', 'Start tonight'),
                  btn('widget:turbo', 'Turbo'),
                  btn('widget:boost', 'Boost'),
                  btn('widget:off', 'Off', 'danger')
                ) +
                jump(
                  'report',
                  'bt',
                  'Quick Settings · ' + (online() ? names[actual()?.mode] || 'Standby' : 'Asleep'),
                  esc(device().name)
                )
            )
          : '')
      );
    }
    fields.widgetCols = v => {
      s.widgetSize = v + 'x' + s.widgetSize.split('x')[1];
      if (v === 1) ui.widgetSample = 'current';
    };
    fields.widgetRows = v => (s.widgetSize = s.widgetSize.split('x')[0] + 'x' + v);
    Object.assign(handlers, {
      chooseWidget(k) {
        const a = s.widgetButtons;
        if (k === 'off') return;
        if (a.includes(k)) a.splice(a.indexOf(k), 1);
        else a.splice(Math.max(0, a.length - 1), 0, k);
      },
      moveWidget(k) {
        show('widgetMove', {
          k,
        });
      },
      changeWidget(delta) {
        const pos = s.widgetButtons.indexOf(ui.form.k);
        arrange('widget', pos, pos + +delta);
        closeSheet();
      },
      resetWidgets() {
        const reference = practice();
        for (const k of Object.keys(reference)) if (k.startsWith('widget')) s[k] = reference[k];
        ui.widgetSample = 'current';
        tip('Widget layout reset');
      },
      widgetOpen() {
        if (!online()) {
          handlers.connect();
          return;
        }
        goTab('tonight');
      },
      widgetFan(delta) {
        if (!widgetFanAllowed(+delta)) return;
        if (s.run) {
          const x = active();
          showError(
            setStage(x.key, {
              f: x.f + +delta,
            })
          );
        } else fields['manual.f'](s.manual.f + +delta);
      },
      widget(k) {
        if (!online()) {
          const review =
            !!s.run ||
            s.link === 'released' ||
            !device().known ||
            !!s.manual ||
            k === 'boost' ||
            k === 'tonight' ||
            k.startsWith('profile_') ||
            k.startsWith('saved_');
          handlers.connect();
          if (!online() || review) return;
        }
        if (k === 'tonight') {
          goTab('tonight');
          return handlers.startNight();
        }
        if (k === 'off') return handlers.off();
        if (k === 'boost') return handlers.boost();
        if (k.startsWith('saved_')) {
          const index = s.presets.findIndex(p => presetId(p) === k);
          if (index >= 0) return handlers.presetStart(index);
          return tip('Choose another preset.');
        }
        if (k.startsWith('profile_')) {
          const p = findProfile(k.slice(8));
          if (!p) return tip('Choose another profile.');
          if (s.run || s.manual) return tip('Finish the active run first.');
          show('widgetNight', {
            id: p.id,
          });
          return;
        }
        if (s.quick[k]) handlers.quick(k);
      },
      startWidgetProfile() {
        handlers.useProfile(ui.form.id);
        handlers.startNight();
      },
    });
    Object.assign(sheetMap, {
      widgetMove: f => [
        'Move ' + esc(new Map(widgetItems()).get(f.k) || 'button'),
        btns(
          btn('changeWidget:-1', 'Move up', 'outline', offIf(s.widgetButtons.indexOf(f.k) === 0)),
          btn(
            'changeWidget:1',
            'Move down',
            'outline',
            offIf(s.widgetButtons.indexOf(f.k) === s.widgetButtons.length - 1)
          )
        ),
      ],
      widgetNight: f => [
        'Start ' + esc(findProfile(f.id).name) + '?',
        info(
          'Use this profile once. Your weekly schedule stays the same.' +
            (chosen().id !== f.id && Object.keys(s.edits).length
              ? ' Existing edits to tonight’s steps will be cleared.'
              : '')
        ) +
          btn('startWidgetProfile', 'Use tonight and start', 'solid full') +
          btn('close', 'Cancel', 'ghost full'),
      ],
    });
    // === History ===
    function feedback(f) {
      return [
        'How did the night feel?',
        info(esc(f.name) + ' · ' + date(f.start)) +
          info('This answer stays with the completed night. You can review any suggested profile change separately.') +
          choose('f.feel', f.feel, ['Too hot', 'Just right', 'Too cold'], 'chips') +
          select('f.bedding', 'Bedding · optional', f.bedding, [
            ['', 'Skip tag'],
            ['Cloud Sheet', 'Cloud Sheet'],
            ['Under duvet', 'Airflow under duvet'],
          ]) +
          btn('recordReview', 'Save check-in', 'solid full', offIf(!f.feel)),
      ];
    }
    function suggestionScreen(f) {
      const p = findProfile(f.id),
        next = f.next,
        old = f.previous;
      if (
        !p ||
        JSON.stringify(old) !== JSON.stringify(p.mid) ||
        JSON.stringify(suggestedMiddle(p, f.feel)) !== JSON.stringify(next)
      )
        return ['Feedback saved', note('Profile changed', 'Review the profile before making another change.', 'warn')];
      const fan = ['cool', 'dry'].includes(old.mode);
      const fmt = v => (fan ? v + '%' : temp(v));
      const diff = (label, key) => metric(label, fmt(old[key]) + ' → ' + fmt(next[key]));
      return [
        'Change Middle for future nights?',
        info(esc(p.name) + ' · ' + esc(f.feel) + ' · Check-in saved') +
          card(
            'Middle · ' + names[old.mode],
            diff(fan ? 'Fan at start' : 'Starting target', fan ? 'f' : 't') +
              (fan && old.quiet ? diff('Asleep fan', 'quietFan') : '') +
              diff(fan ? 'Fan at end' : 'Ending target', fan ? 'to' : 'tTo')
          ) +
          info(esc(impact(p))) +
          info('The completed night and any running programme keep their settings.') +
          btn('applyReview', 'Apply to profile', 'solid full') +
          btn('close', 'Keep profile as it is', 'ghost full'),
      ];
    }
    sheetMap.suggestion = suggestionScreen;
    Object.assign(handlers, {
      checkin(k) {
        const r = recordFor(k || s.recap || 'sample1'),
          prior = s.savedCheckins[r.key];
        show('feedback', {
          id: r.profileId,
          key: r.key,
          name: r.name,
          start: r.start,
          feel: prior?.feel || '',
          bedding: prior?.bedding || '',
        });
      },
      recordReview() {
        const f = ui.form,
          p = findProfile(f.id),
          r = recordFor(f.key);
        if (!f.feel || r.type !== 'night' || r.key !== f.key || r.start !== f.start)
          return showError('Choose a completed night and a rating.');
        const prior = s.savedCheckins[f.key],
          review = {
            ...copy(f),
            at: s.now,
            applied: prior?.applied || false,
          };
        s.reviews = s.reviews.filter(x => x.key !== f.key);
        s.reviews.unshift(review);
        s.savedCheckins[f.key] = review;
        if (s.recap === f.key) s.recap = null;
        const change = suggestedMiddle(p, f.feel),
          stale = r.originalMiddle && JSON.stringify(r.originalMiddle) !== JSON.stringify(p?.mid);
        if (change && !stale && !review.applied)
          show('suggestion', {
            ...review,
            next: change,
            previous: copy(p.mid),
          });
        else {
          closeSheet();
          tip(
            f.feel === 'Just right' || review.applied
              ? 'Feedback saved · profile unchanged'
              : stale
                ? 'Feedback saved · profile has changed'
                : 'Feedback saved · no compatible change within the limits'
          );
        }
      },
      applyReview() {
        const f = ui.form,
          p = findProfile(f.id),
          review = s.savedCheckins[f.key];
        if (
          !p ||
          review?.applied ||
          review?.feel !== f.feel ||
          JSON.stringify(p.mid) !== JSON.stringify(f.previous) ||
          JSON.stringify(suggestedMiddle(p, f.feel)) !== JSON.stringify(f.next)
        )
          return showError('Check this profile again before applying.');
        const proposed = {
          ...p,
          mid: copy(f.next),
        };
        if (compile(proposed, p.bed, nextAt(p.bed, p.usual)).error)
          return showError('These settings would create an invalid programme.');
        reviseProfile(proposed);
        review.applied = true;
        const saved = s.reviews.find(x => x.key === f.key);
        if (saved) saved.applied = true;
        const rec = s.records.find(r => r.key === f.key);
        if (rec)
          rec.events.push({
            at: s.now,
            detail: 'Middle updated for future nights',
          });
        closeSheet();
        tip('Profile updated for future nights');
      },
    });
    const phaseColours = ['#ffb05c', '#bd91ff', '#64c5ff', '#5c70ea'],
      sleepModes = ['Awake', 'REM', 'Light', 'Deep'];
    const sortTitles = {
      trend: 'Sleep and BedJet use',
      nights: 'Selected night',
      stages: 'Sleep and programme',
      figures: 'Sleep figures',
      compare: 'Compared with your average',
      noticed: 'Check-in',
      timeline: 'Stage by stage',
      history: 'BedJet use',
    };
    const avg = (a, fn) => (a.length ? Math.round(sum(a, fn) / a.length) : 0);
    function sleepPieces(r) {
      if (!s.health || !r.asleep || !/^sample\d+$/.test(r.key) || Number(r.key.slice(6)) % 4 === 0) return [];
      // Two gaps split the sample into three non-overlapping sessions.
      const seed = day(r.start),
        total = r.asleep,
        a = Math.round((total * 120) / 403),
        b = Math.round((total * 167) / 403),
        buckets = [a, b, total - a - b];
      let at = r.start + 8,
        segments = [];
      const add = (kind, d) => {
        if (d > 0)
          segments.push({
            kind,
            d,
            at,
          });
        at += d;
      };
      for (const [i, len] of buckets.entries()) {
        const deep = Math.round(len * (0.24 + Math.abs((seed + i) % 5) * 0.018)),
          rem = Math.round(len * (0.16 + i * 0.055));
        const light = len - deep - rem;
        add(2, Math.floor(light * 0.42));
        add(3, deep);
        add(2, light - Math.floor(light * 0.42));
        add(1, rem);
        if (i < 2) add(0, 15);
      }
      return segments;
    }
    const sleepSum = (pieces, i) =>
      sum(
        pieces.filter(t => t.kind === i),
        t => t.d
      );
    function programmeAt(r, at) {
      return versions(r)
        .at(-1)
        .stages.find(x => x.at <= at && at < x.at + x.d);
    }
    function probeLabel(r, pieces, at) {
      const item = pieces.find(x => x.at <= at && at < x.at + x.d),
        step = programmeAt(r, at);
      const time = hm(at) + ' · ' + (item ? sleepModes[item.kind] + ' · ' : '');
      if (at >= r.actualEnd) return time + 'After use';
      const planned = step ? level(step) : 'No programme';
      if (!r.playback) return time + 'Plan · ' + planned;
      if (r.interruptions?.some(x => x.at <= at && at < x.at + x.d)) return time + 'Programme stopped · before Resume';
      const seen = r.playback.find(x => x.at <= at && at < x.at + x.d);
      const detail = !seen ? 'No confirmed reading' : (seen.temporary ? 'Temporary ' : '') + level(seen);
      const extra = !seen || !step || differentOutput(step, seen) ? '\nFinal plan · ' + planned : '';
      return time + 'Demo · ' + detail + extra;
    }
    function playbackJumps(r, stages) {
      if (!r.playback?.length) return [];
      // A difference can start at a boundary in either row. Ignore unreported intervals.
      let first;
      for (const row of r.playback) {
        const x = stages.find(x => x.at < row.at + row.d && x.at + x.d > row.at && differentOutput(x, row));
        if (x) {
          first = Math.max(row.at, x.at);
          break;
        }
      }
      const silent = r.playback.find(x => x.mode === 'pause')?.at;
      const entries = [
        [first, 'First difference'],
        [silent, '0% fan'],
        [r.interruptions?.[0]?.at, 'Between runs'],
        [r.wake, 'Wake'],
      ];
      return entries.filter(
        ([at], i) => at != null && at >= r.start && at < r.actualEnd && entries.findIndex(e => e[0] === at) === i
      );
    }
    function historyBands(rows) {
      const bands = [];
      for (const x of rows) {
        const prev = bands.at(-1);
        if (prev && prev.at + prev.d === x.at && !differentOutput(x, prev)) prev.d += x.d;
        else
          bands.push({
            ...x,
          });
      }
      return bands;
    }
    function historyTrack(r, parts) {
      const stages = versions(r).at(-1).stages,
        first = r.start,
        end = Math.max(r.end, r.actualEnd, parts.length ? parts.at(-1).at + parts.at(-1).d : r.end),
        span = end - first;
      const jumps = playbackJumps(r, stages),
        initial = jumps.find(([, k]) => k !== 'Wake')?.[0] ?? first + 30;
      const t = clamp(ui.probe ?? initial, first, end - 1),
        pos = x => 'left:' + (100 * (x.at - first)) / span + '%;width:' + (100 * x.d) / span + '%';
      const label = esc(probeLabel(r, parts, t)),
        offset = parts.length ? 4 : 0,
        show = Array.isArray(r.playback);
      const bands = (rows, i) =>
        historyBands(rows)
          .map(
            x =>
              '<i class="fanBand ' +
              x.mode +
              '" style="' +
              pos(x) +
              ';--fan:' +
              x.f +
              '%;top:calc(' +
              i +
              ' * 1.65rem + .23rem)"></i>'
          )
          .join('');
      const prompt = show
        ? 'Drag to compare the demo with the final plan. Stripes mark 0% fan. Gaps mean no confirmed reading.'
        : 'Drag to inspect the final plan. No demo playback was recorded.';
      return (
        '<div class="probe" data-key="' +
        esc(r.key) +
        '" style="--lines:' +
        (offset + (show ? 2 : 1)) +
        ';--mark:' +
        (100 * (t - first)) / span +
        '%"><div class="probeNames">' +
        (parts.length ? sleepModes.map(k => '<span>' + k + '</span>').join('') : '') +
        (show ? '<span>Demo</span>' : '') +
        '<span>Plan</span></div><div class="probeGraphic">' +
        parts
          .map(
            x =>
              '<i style="' +
              pos(x) +
              ';top:calc(' +
              x.kind +
              ' * 1.65rem + .23rem);background:' +
              phaseColours[x.kind] +
              '"></i>'
          )
          .join('') +
        (show
          ? bands(r.playback, offset) +
            (r.interruptions || [])
              .map(
                x =>
                  '<i class="cover-interrupted" style="' + pos(x) + ';top:calc(' + offset + ' * 1.65rem + .23rem)"></i>'
              )
              .join('')
          : '') +
        bands(stages, offset + (show ? 1 : 0)) +
        '<span class="probeLine"></span><input type="range" aria-label="Inspect time and settings" aria-valuetext="' +
        label +
        '" min="' +
        first +
        '" max="' +
        (end - 1) +
        '" value="' +
        t +
        '" class="probeSlider" data-probe></div><div class="between probeScale">' +
        [0, 0.33, 0.67, 1].map(v => '<span>' + hm(first + Math.round(span * v)) + '</span>').join('') +
        '</div></div><output class="probeOutput" aria-live="polite">' +
        label +
        '</output>' +
        (jumps.length
          ? '<div class="chips">' +
            jumps.map(([t, k]) => btn('inspectTime:' + t, k + ' · ' + hm(t), 'outline')).join('') +
            '</div>'
          : '') +
        info(
          prompt +
            (show && r.interruptions?.length ? ' A dotted band marks the time before Resume.' : '') +
            (parts.length ? ' Sleep stages are illustrative.' : '')
        )
      );
    }
    handlers.inspectTime = at => {
      const field = by('view').querySelector('[data-probe]');
      if (field) {
        field.value = at;
        field.dispatchEvent(
          new Event('input', {
            bubbles: true,
          })
        );
      }
    };
    document.addEventListener('input', e => {
      if (!e.target.hasAttribute('data-probe')) return;
      const a = e.target,
        chart = a.closest('.probe'),
        r = recordFor(chart.dataset.key),
        pieces = sleepPieces(r),
        t = (ui.probe = Number(a.value)),
        text = probeLabel(r, pieces, t);
      chart.nextElementSibling.textContent = text;
      chart.style.setProperty('--mark', (100 * (t - r.start)) / (a.max - r.start + 1) + '%');
      a.setAttribute('aria-valuetext', text);
    });
    function historyPage() {
      const records = historyList(ui.days),
        count = ui.allRecords ? records.length : Math.min(7, records.length);
      const choice = choose('ui.days', ui.days, [
        [7, '7 days'],
        [30, '30 days'],
        [90, '90 days'],
      ]);
      const period = historyWindow(ui.days);
      if (!records.length)
        return (
          top('Night history', btn('page:recap', 'Recap', 'tiny')) +
          choice +
          note(
            'No completed records here',
            'Choose a wider date range or start a sample programme with history enabled.'
          ) +
          jump('page:nightSettings', 'list', 'History settings', 'Keep ' + s.historyDays + ' days')
        );
      const pos = clamp(ui.historyPos || 0, 0, records.length - 1),
        r = records[pos],
        review = s.savedCheckins[r.key],
        pieces = sleepPieces(r);
      const cache = records.map(sleepPieces),
        has = pieces.length > 0;
      const earlier = s.health && r.asleep ? earlierNights(historyList(Math.min(s.historyDays, ui.days + 14)), r) : [],
        tracked = earlier.map(sleepPieces).filter(xs => xs.length > 0);
      const fullNights = representativeNights(records.filter(completedNight)),
        central = usualBedtime(fullNights.map(x => tod(x.start)));
      const recent = fullNights.filter(x => s.health && x.asleep);
      const numberOfRecords = records.length,
        peak = Math.max(600, ...records.map(x => Math.max(x.elapsed, (x.asleep || 0) + 30)));
      const pageSize = 7,
        lo = Math.floor(pos / pageSize) * pageSize,
        ids = Array.from(
          {
            length: Math.min(pageSize, records.length - lo),
          },
          (_, i) => lo + i
        ).reverse();
      const bar = i => {
        const x = records[i],
          segments = cache[i],
          picked = i === pos;
        const segs = segments.length
          ? [0, 1, 2, 3]
              .map(
                k =>
                  '<i style="height:' +
                  (100 * sleepSum(segments, k)) / peak +
                  '%;background:' +
                  phaseColours[k] +
                  '"></i>'
              )
              .join('')
          : '';
        return btn(
          'pickRecord:' + i,
          '<span class="stackedNight">' +
            segs +
            '</span><span class="useBar"><i style="height:' +
            clamp((100 * x.elapsed) / peak, 2, 100) +
            '%"></i></span><span>' +
            shortDay(x.start).slice(0, 2) +
            '<br>' +
            new Date(Date.UTC(2026, 11, 17 + day(x.start))).getUTCDate() +
            '</span>',
          'nightBar ' + (picked ? 'selected ' : '') + (x.endState === 'unknown' ? 'unconfirmed' : ''),
          'aria-pressed="' +
            picked +
            '" aria-label="' +
            esc(date(x.start) + ' · ' + recordTimes(x) + ' · ' + x.name + ' · ' + recordMinutes(x)) +
            '"'
        );
      };
      const trend =
        stats(
          [
            recent.length ? 'Average asleep' : 'Full nights',
            recent.length
              ? duration(avg(recent, x => x.asleep))
              : fullNights.length
                ? duration(avg(fullNights, x => x.elapsed))
                : '—',
          ],
          ['Usual bedtime', central ? hm(central.centre) : '—']
        ) +
        info(
          numberOfRecords +
            ' BedJet ' +
            (numberOfRecords === 1 ? 'record' : 'records') +
            ' · ' +
            recent.length +
            ' tracker ' +
            (recent.length === 1 ? 'sample' : 'samples')
        ) +
        '<div class="nightBars ' +
        (!recent.length ? 'usageOnly' : '') +
        '">' +
        ids.map(bar).join('') +
        '</div>' +
        (recent.length
          ? '<div class="chartLegend">' +
            sleepModes
              .map((n, i) => '<span><i style="background:' + phaseColours[i] + '"></i>' + n + '</span>')
              .join('') +
            '</div>'
          : '') +
        btn('sessionList', icon('list') + 'Choose a session', 'soft full') +
        info('Lower bars show programme duration, including silent steps. Tap a date to check the readings.') +
        (records.some(x => x.endState === 'unknown')
          ? info('Striped bars have an unconfirmed finish. Their planned duration is excluded from averages.')
          : '') +
        (records.length > 7
          ? btns(
              btn('historyGroup:1', 'Earlier dates', 'outline', offIf(lo + 7 >= records.length)),
              btn('historyGroup:-1', 'Later dates', 'outline', offIf(lo === 0))
            )
          : '');
      const section = {
        trend,
        nights:
          '<div class="between"><div class="prevArrow">' +
          ib('browseHistory:1', 'chevron_next', 'Previous night').replace(
            'aria-label=',
            offIf(pos === records.length - 1) + ' aria-label='
          ) +
          '</div><div class="pickedDate"><b>' +
          date(r.start) +
          '</b>' +
          info(esc(r.name) + ' · ' + recordTimes(r)) +
          '</div>' +
          ib('browseHistory:-1', 'chevron_next', 'Next night').replace(
            'aria-label=',
            offIf(pos === 0) + ' aria-label='
          ) +
          '</div>' +
          uncertainty(r) +
          btn('record:' + r.key, 'Night details', 'outline full') +
          (r.playback ? btn('coverage:' + r.key, 'Reading coverage', 'soft full') : ''),
        stages:
          historyTrack(r, pieces) +
          summary(
            'Final plan',
            versions(r)
              .at(-1)
              .stages.map(x => metric(hm(x.at), level(x)))
              .join('')
          ),
        figures: has
          ? stats(['Asleep', duration(r.asleep)], ['In bed', duration(r.asleep + 30)]) +
            stats(
              ['Woke up', pieces.filter(x => x.kind === 0).length + ' times'],
              ['Asleep in bed', Math.round((100 * r.asleep) / (r.asleep + 30)) + '%']
            )
          : s.health && r.asleep
            ? stats(['Asleep', duration(r.asleep)], ['Sleep stages', 'Totals only'])
            : '',
        compare: has
          ? tracked.length >= 2
            ? sleepModes
                .map((name, k) => {
                  const amount = sleepSum(pieces, k),
                    mean = avg(tracked, t => sleepSum(t, k)),
                    delta = amount - mean,
                    limit = Math.max(220, amount, ...tracked.map(t => sleepSum(t, k)));
                  return (
                    '<div>' +
                    metric(name, duration(amount) + ' · ' + (delta > 0 ? '+' : '') + delta + ' min') +
                    '<div class="compareLine"><i style="width:' +
                    (amount * 100) / limit +
                    '%;background:' +
                    phaseColours[k] +
                    '"></i><b style="left:' +
                    (mean * 100) / limit +
                    '%"></b></div></div>'
                  );
                })
                .join('') +
              info(
                'Marker · ' +
                  tracked.length +
                  ' earlier ' +
                  (tracked.length === 1 ? 'night' : 'nights') +
                  ' with stages out of ' +
                  earlier.length +
                  '.'
              ) +
              btn('compareBasis', 'See included nights', 'outline full')
            : info(
                tracked.length
                  ? 'One earlier night with stages. Showing this night without a trend.'
                  : 'No earlier nights with comparable readings.'
              ) + btn('compareBasis', 'See included nights', 'outline full')
          : s.health && r.asleep
            ? info('This sample has a sleep total only. Stage differences are unavailable.')
            : '',
        noticed:
          r.type === 'night'
            ? (review
                ? metric(esc(review.name), esc(review.feel)) +
                  info(esc(review.bedding || 'No bedding tag') + (review.applied ? ' · Profile updated' : ''))
                : info('How did ' + esc(r.name) + ' feel?')) +
              btn('checkin:' + r.key, review ? 'Edit check-in' : 'Morning check-in', 'soft full')
            : '',
        timeline: has
          ? pieces
              .map(x => {
                const step = programmeAt(r, x.at);
                return (
                  '<div class="stageLine"><span>' +
                  hm(x.at) +
                  '</span><span class="sleepBand" style="--d:' +
                  x.kind +
                  ';--sc:' +
                  phaseColours[x.kind] +
                  '"><b>' +
                  sleepModes[x.kind] +
                  '</b><span>' +
                  x.d +
                  ' min</span></span><span class="sleepSet ' +
                  (step?.mode || 'pause') +
                  '">' +
                  (step?.t ? temp(step.t) : '0%') +
                  '</span></div>'
                );
              })
              .join('') + info('BedJet targets shown at the start of each sleep stage.')
          : '',
        history:
          jump('page:nightSettings', 'list', 'History settings', 'Keep ' + s.historyDays + ' days') +
          records
            .slice(0, count)
            .map(x =>
              jump(
                'record:' + x.key,
                x.type === 'night' ? 'moon' : 'alarm',
                date(x.start) + ' · ' + esc(x.name),
                recordTimes(x) +
                  ' · ' +
                  recordMinutes(x) +
                  (x.asleep && s.health ? ' · ' + duration(x.asleep) + ' asleep' : '')
              )
            )
            .join('') +
          (records.length > 7
            ? btn(
                'toggleRecords',
                ui.allRecords ? 'Show fewer' : 'Show all ' + records.length + ' records',
                'outline full'
              )
            : '') +
          jump('page:csv', 'share', 'CSV export', 'Inspect stages and revisions') +
          btn('summaryCsv', 'Download history CSV', 'outline full') +
          info(
            s.health && s.allowedSleepExport
              ? 'Sample sleep included.'
              : 'Sample sleep excluded. Change this under Health Connect.'
          ),
      };
      return (
        top('Night history', btn('page:recap', 'Recap', 'tiny')) +
        choice +
        '<div class="between">' +
        info('End dates · ' + date(period.first * 1440) + ' – ' + date(period.today * 1440)) +
        btn('resetHistoryOrder', 'Reset order', 'tiny') +
        '</div>' +
        info('Demo records · Drag the handles to move sections.') +
        s.order
          .map(k =>
            section[k]
              ? '<section class="panel historyBlock" data-order="history" data-key="' +
                k +
                '">' +
                heading(
                  sortTitles[k],
                  btn('historyOrder:' + k, '⠿', 'handle', 'data-handle aria-label="Move ' + sortTitles[k] + '"')
                ) +
                section[k] +
                '</section>'
              : ''
          )
          .join('') +
        jump('page:sleep', 'heart', 'Health Connect', s.health ? 'Compare tracker intervals' : 'Sample sleep off')
      );
    }
    function pickHistory(i) {
      ui.historyPos = clamp(i, 0, historyList(ui.days).length - 1);
      ui.probe = null;
    }
    fields['ui.days'] = v => {
      ui.days = v;
      ui.historyPos = 0;
      ui.allRecords = false;
      ui.probe = null;
    };
    sheetMap.historyOrder = f => [
      'Move ' + sortTitles[f.k],
      btns(
        btn('reorderHistory:-1', 'Move up', 'outline', offIf(s.order.indexOf(f.k) === 0)),
        btn('reorderHistory:1', 'Move down', 'outline', offIf(s.order.indexOf(f.k) === s.order.length - 1))
      ),
    ];
    Object.assign(handlers, {
      historyOrder(k) {
        show('historyOrder', {
          k,
        });
      },
      reorderHistory(delta) {
        const i = s.order.indexOf(ui.form.k);
        arrange('history', i, i + Number(delta));
        closeSheet();
      },
      resetHistoryOrder() {
        s.order = practice().order;
        ui.scrollPage = 0;
        tip('Original section order restored');
      },
      pickRecord(i) {
        pickHistory(+i);
      },
      browseHistory(di) {
        pickHistory((ui.historyPos || 0) + Number(di));
      },
      historyGroup(di) {
        pickHistory((Math.floor((ui.historyPos || 0) / 7) + Number(di)) * 7);
      },
      summaryCsv() {
        download('Nocturne-demo-history.csv', historyCsv(historyList(ui.days)), 'text/csv');
      },
    });
    // === Copies ===
    function filePicker() {
      return (
        '<label class="fileSelect">Choose a preview file<input aria-label="Choose a preview file" id="importJson" type="file" accept=".json,application/json"></label>' +
        info(
          'This browser preview accepts its own JSON files only. Files are read locally. Keep Android backups separate.'
        ) +
        (ui.fileIssue ? note('File not opened', ui.fileIssue, 'warn') : '')
      );
    }
    document.addEventListener('change', async e => {
      if (e.target.id !== 'importJson') return;
      const input = e.target,
        file = input.files?.[0];
      if (!file) return;
      const token = {};
      ui.reading = token;
      ui.fileIssue = '';
      input.disabled = true;
      document.querySelector('button[data-act="restoreConfirm"]').disabled = true;
      input.parentElement.appendChild(document.createTextNode('Checking this preview file…'));
      try {
        if (file.size > byteLimit) throw Error('size');
        const result = parseFile(await file.text());
        if (ui.reading !== token || ui.page !== 'restore') return;
        Object.assign(ui, {
          upload: result.data,
          uploadTitle: result.profile ? 'Selected profile' : 'Selected backup',
          fileIssue: '',
          profileOnly: result.profile,
          restoreFrom: 'file',
          restoreKind: result.data.meta.partial ? 'profiles' : 'full',
          importId: null,
          strategy: 'copy',
        });
      } catch (err) {
        if (ui.reading !== token || ui.page !== 'restore') return;
        ui.fileIssue =
          err?.message === 'size'
            ? 'Choose a preview JSON under 6 MB.'
            : 'Choose an intact Nocturne browser preview backup or profile. No changes made.';
      }
      ui.reading = null;
      render();
    });
    function snapshotView() {
      return card(
        'Snapshots',
        info(
          'A change keeps the previous settings. The demo also captures a daily copy. It keeps the latest 20 automatic copies and all your named snapshots until you remove them.'
        ) +
          textField('ui.snapshotLabel', 'Label', ui.snapshotLabel || '') +
          btn('keepSnapshot', 'Snapshot now', 'outline full') +
          (s.snapshots || [])
            .map(
              x =>
                '<div class="split"><div class="grow"><b>' +
                esc(x.label) +
                '</b>' +
                info(date(x.t) + ' · ' + hm(x.t)) +
                '</div>' +
                btn('restoreSnapshot:' + x.id, 'Review', 'tiny') +
                (x.manual ? ib('removeSnapshot:' + x.id, 'trash', 'Remove ' + x.label) : '') +
                '</div>'
            )
            .join('') +
          info('Snapshots cover settings and profiles. For night history, use a full copy.')
      );
    }
    Object.assign(handlers, {
      keepSnapshot() {
        if (!ui.snapshotLabel?.trim()) return tip('Enter a label for your snapshot.');
        snapshotSettings(ui.snapshotLabel.trim(), localSettings(s), true);
        ui.snapshotLabel = '';
        tip('Named snapshot saved');
      },
      restoreSnapshot(id) {
        const entry = s.snapshots.find(x => x.id === id);
        if (!entry) return;
        openPage('restore');
        Object.assign(ui, {
          upload: archiveSettings(entry.settings),
          restoreFrom: 'file',
          uploadTitle: entry.label,
          restoreKind: 'settings',
          profileOnly: false,
        });
      },
      removeSnapshot(id) {
        const x = s.snapshots.find(r => r.id === id);
        if (x?.manual)
          show('dropSnapshot', {
            id,
            label: x.label,
          });
      },
      removeSnapshotYes() {
        s.snapshots = s.snapshots.filter(x => x.id !== ui.form.id || !x.manual);
        closeSheet();
        tip('Named snapshot removed');
      },
    });
    sheetMap.dropSnapshot = f => [
      'Remove this snapshot?',
      note(esc(f.label), 'Only this named copy will be removed from the preview.', 'warn') +
        btn('removeSnapshotYes', 'Remove snapshot', 'danger full') +
        btn('close', 'Keep snapshot', 'ghost full'),
    ];
    function diagnosticContent(trace = false) {
      const data = {
        app: 'Nocturne browser preview · 2.1.0',
        sampleDataOnly: true,
        connection: s.link,
        unit: 'Sample ' + (s.device + 1),
        alarmSource: sourceName(),
        notifications: s.notifications,
        exactReminders: s.exact,
        activeRun: s.run?.type || 'None',
        manual: s.manual?.mode || 'None',
        timerConfirmed: s.manual?.verified ?? 'Not applicable',
      };
      const events = trace
        ? refreshTrace()?.events
        : s.log.slice(0, 35).map(e => ({
            minutesAgo: s.now - e.t,
            message: e.message,
          }));
      if (ui.exactTimes) data.sampleAlarm = s.alarm == null ? 'None' : hm(s.alarm);
      data.events = (events || []).map(e => ({
        ...e,
        message: ui.exactTimes ? e.message : e.message.replace(/\b\d{2}:\d{2}\b/g, '[time]'),
      }));
      return JSON.stringify(data, null, 2);
    }
    function diagnosticsView() {
      const x = refreshTrace();
      return (
        card(
          'Diagnostics',
          info(
            'Review a sample report before downloading. No phone identifiers, system records or real Bluetooth events are collected.'
          ) +
            toggle('ui.exactTimes', 'Include exact sample alarm times', !!ui.exactTimes) +
            btn('readDiag', 'Review diagnostics', 'outline full') +
            info(
              'A trace records up to 25 demo minutes. It stays in memory and clears 15 demo minutes after stopping or when you reload.'
            ) +
            (x
              ? (x.stop == null
                  ? btn('stopTrace', 'Stop recording · ' + duration(s.now - x.start), 'outline full')
                  : info('Stopped · clears at ' + hm(x.stop + 15))) +
                btns(btn('readDiag:trace', 'Review trace', 'soft'), btn('deleteTrace', 'Clear', 'ghost'))
              : btn('startTrace', 'Record a bug trace', 'outline full'))
        ) +
        card(
          'Updates and source',
          info('The demo follows Nocturne 2.1.0. These links open the project in your browser.') +
            '<a href="https://github.com/Willzy12h/bedjet-android/releases" target="_blank" rel="noopener noreferrer">View release notes</a><a href="https://github.com/Willzy12h/bedjet-android/tree/v2.1.0" target="_blank" rel="noopener noreferrer">Nocturne source on GitHub</a>'
        )
      );
    }
    Object.assign(handlers, {
      startTrace() {
        traces.set(s, {
          start: s.now,
          stop: null,
          events: [],
        });
        log('Demo trace started');
        tip('Recording simulated events');
      },
      stopTrace() {
        const x = refreshTrace();
        if (x) x.stop = s.now;
      },
      deleteTrace() {
        traces.delete(s);
        tip('Trace cleared');
      },
      readDiag(k) {
        show('diagnostics', {
          trace: k === 'trace',
        });
      },
      saveDiag() {
        const t = ui.form.trace;
        if (t && !refreshTrace()) return showError('Trace has expired.');
        download('Nocturne-demo-' + (t ? 'trace' : 'diagnostics') + '.json', diagnosticContent(t), 'application/json');
      },
    });
    sheetMap.diagnostics = f => [
      f.trace ? 'Sample trace' : 'Diagnostics',
      info('This file contains events and settings from the simulator.') +
        '<pre class="code">' +
        esc(diagnosticContent(f.trace)) +
        '</pre>' +
        btn('saveDiag', 'Download this report', 'solid full'),
    ];
    // === Clipboard ===
    async function copyTextLocal(text, el) {
      const fallback = () => {
        const out = by(el);
        if (!out) return;
        out.hidden = false;
        out.focus();
        out.select();
      };
      try {
        await navigator.clipboard.writeText(text);
        const x = by(el + 'Status');
        if (x) x.textContent = 'Copied';
      } catch {
        fallback();
        const x = by(el + 'Status');
        if (x) x.textContent = 'Select the text and copy it.';
      }
    }
    function copyFallback(id, text) {
      return (
        '<div id="' +
        id +
        'Status" role="status" class="ok"></div><textarea hidden rows="6" class="reviewNote" aria-label="Text to copy" readonly id="' +
        id +
        '">' +
        esc(text) +
        '</textarea>'
      );
    }
    // === Night panels ===
    // Rehearse the compiled programme without changing the running night.
    const firstRehearsalTime = p => Math.max(p.start, s.now);
    function rehearsalReadout(p, at) {
      const { time, x, off, next } = rehearsalPoint(p, at);
      const title = off ? 'Planned Off' : level(x),
        caption = off
          ? 'Programme finished'
          : x.temporary
            ? x.boost
              ? 'Temporary Boost'
              : 'Temporary action'
            : slotName(x) + ' · Step ' + (x.index + 1) + ' of ' + p.stages.length;
      const context = off
        ? 'The BedJet is in standby.'
        : !next
          ? 'Off at ' + hm(p.end)
          : x.mode === 'pause'
            ? 'Airflow resumes at ' + hm(next.at) + ' · ' + level(next)
            : 'Next at ' + hm(next.at) + ' · ' + level(next);
      return (
        '<div class="between">' +
        pill(shortDay(time) + ' · ' + hm(time)) +
        '<span>' +
        esc(caption) +
        '</span></div><div class="rehearsalMode ' +
        (off ? 'off' : x.mode) +
        '">' +
        icon(off ? 'off' : x.mode === 'pause' ? 'moon' : x.mode) +
        '<b>' +
        esc(title) +
        '</b></div>' +
        info(esc(context))
      );
    }
    function rehearsalDescription(p, at) {
      const { x } = rehearsalPoint(p, at);
      return dh(at) + ' · ' + (x ? level(x) : 'Planned Off');
    }
    function rehearsalChart(p, t) {
      const start = firstRehearsalTime(p),
        end = p.end,
        span = end - start;
      const bars = forecastStages(p)
        .filter(x => x.until > start)
        .map(
          x =>
            '<i class="' +
            x.mode +
            '" data-band="' +
            x.index +
            '" style="--share:' +
            (x.until - Math.max(start, x.at)) +
            ';--height:' +
            Math.max(x.f, 5) +
            '%"></i>'
        )
        .join('');
      return (
        '<div class="scrub" style="--pct:' +
        (100 * (t - start)) / span +
        '%"><div class="railBox" aria-hidden="true"><div class="timePlot">' +
        bars +
        '<span class="needle"></span></div></div><input type="range" aria-label="Rehearsal time" aria-valuetext="' +
        esc(rehearsalDescription(p, t)) +
        '" data-field="rehearse.at" min="' +
        start +
        '" max="' +
        end +
        '" step="1" value="' +
        t +
        '"></div>'
      );
    }
    function rehearseView(f) {
      const p = f.plan,
        start = firstRehearsalTime(p);
      if (p.error || start >= p.end)
        return ['Rehearse tonight', note('Review the timing', esc(p.error || 'This programme has finished.'), 'warn')];
      const skip = nextSilent(p, start),
        shortcut = skip && skip.at > start && skip.at !== p.wake;
      const jumps = [
        [start, s.run ? 'Now' : 'Start'],
        ...(shortcut ? [[skip.at, '0% fan']] : []),
        ...(p.wake > start && p.wake < p.end ? [[p.wake, 'Wake']] : []),
        [p.end, p.wake === p.end ? 'Wake & Off' : 'Off'],
      ];
      return [
        'Rehearse tonight',
        '<div class="between"><b>' +
          esc(p.name) +
          '</b>' +
          pill('Preview only', 'accent') +
          '</div><div class="rehearsalReadout" id="rehearsalReadout">' +
          rehearsalReadout(p, f.at) +
          '</div><div>' +
          rehearsalChart(p, f.at) +
          '<div class="between plotScale">' +
          info(hm(start)) +
          info(hm(p.end)) +
          '</div></div><div class="rehearseJump' +
          (jumps.length === 4 ? ' fourJumps' : '') +
          '">' +
          jumps
            .map(([t, label]) =>
              btn(
                'seek:' + t,
                '<span>' + label + info(hm(t)) + '</span>',
                t === f.at ? 'soft' : 'outline',
                'aria-pressed="' + (t === f.at) + '"'
              )
            )
            .join('') +
          '</div>' +
          btns(
            btn('seek:previous', 'Previous step', 'outline', offIf(f.at === start)),
            btn('seek:next', 'Next step', 'outline', offIf(f.at === p.end))
          ) +
          btns(
            btn('seek:priorOutput', 'Previous change', 'ghost', offIf(f.at === start)),
            btn('seek:nextOutput', 'Next change', 'ghost', offIf(f.at === p.end))
          ) +
          info('Drag to inspect any minute. Your night and the demo clock stay as they are.') +
          (canCheckPlan(p)
            ? btn('verifyCopy', 'Check all ' + (p.end - s.now) + ' minutes on a copy', 'outline full')
            : '') +
          (p.temp ? info('Includes the temporary action until ' + hm(p.temp.until) + '.') : ''),
      ];
    }
    function seekRehearsal(value) {
      const f = ui.form,
        p = f.plan,
        start = firstRehearsalTime(p);
      const jumps =
        value === 'nextOutput' || value === 'priorOutput'
          ? outputBoundaries(p, start)
          : [
              start,
              ...forecastStages(p)
                .map(x => x.at)
                .filter(t => t > start),
              p.end,
            ];
      if (value === 'nextOutput') value = 'next';
      if (value === 'priorOutput') value = 'previous';
      f.at =
        value === 'next'
          ? (jumps.find(t => t > f.at) ?? p.end)
          : value === 'previous'
            ? ([...jumps].reverse().find(t => t < f.at) ?? start)
            : clamp(Number(value), start, p.end);
    }
    fields['rehearse.at'] = seekRehearsal;
    // A cursor move affects only this sheet. Preserve focus, scroll position and the saved night.
    function syncRehearsal() {
      const el = by('sheet').querySelector('[data-field="rehearse.at"]'),
        t = ui.form.at;
      if (!el) return;
      el.value = el.defaultValue = String(t);
      el.parentNode.style.setProperty('--pct', (100 * (t - el.min)) / (el.max - el.min) + '%');
      paintRehearsal(el, t);
    }
    function paintRehearsal(el, t) {
      const p = ui.form.plan;
      el.setAttribute('aria-valuetext', rehearsalDescription(p, t));
      by('rehearsalReadout').innerHTML = rehearsalReadout(p, t);
      const runButton = by('sheet').querySelector('[data-act="runToCursor"]');
      if (runButton) runButton.textContent = 'Run sample to ' + hm(t);
      for (const b of by('sheet').querySelectorAll('[data-act^="seek:"]')) {
        const k = b.dataset.act.slice(5);
        if (['next', 'previous', 'priorOutput', 'nextOutput'].includes(k))
          b.disabled = t === (k.startsWith('next') ? p.end : firstRehearsalTime(p));
        else {
          b.className = +k === t ? 'soft' : 'outline';
          b.setAttribute('aria-pressed', String(+k === t));
        }
      }
    }
    function timeDelta(r) {
      const diff = r.wake - r.from;
      return diff ? duration(Math.abs(diff)) + (diff > 0 ? ' later' : ' earlier') : 'Wake unchanged';
    }
    function reviewTitle(r) {
      return r.from === r.wake ? 'Wake stays at ' + hm(r.wake) : 'Wake ' + hm(r.from) + ' to ' + hm(r.wake);
    }
    function alarmNotice(p) {
      const r = currentReview(p);
      if (!r || p.type !== 'night' || inlineHistory(p, r)) return '';
      return btn(
        'whatChanged',
        icon('alarm') +
          '<span class="grow">' +
          reviewTitle(r) +
          info('What changed?') +
          '</span>' +
          icon('chevron_next'),
        'item changeNotice'
      );
    }
    function reviewTable(r) {
      const pair = (label, a, b) =>
        '<div><span>' + label + '</span><span>' + hm(a) + '</span><b>' + hm(b) + '</b></div>';
      return (
        '<div class="compareTimes"><div><span></span><span>Before</span><span>New plan</span></div>' +
        pair('Wake', r.from, r.wake) +
        pair('Off', r.oldEnd, r.end) +
        '</div>'
      );
    }
    function retained(r) {
      if (!r.edits) return '';
      const n = r.kept;
      return n === r.edits ? (n === 1 ? '1 edit kept' : n + ' edits kept') : n + ' of ' + r.edits + ' edits still fit';
    }
    function reviewRows(r) {
      const span = x => (x ? hm(x.at) + '–' + hm(x.until) : '—');
      return r.rows
        .map(row => {
          const x = row.next || row.old;
          let kind = !row.next
            ? 'Removed'
            : !row.old
              ? 'Added'
              : row.edited && row.kept
                ? 'Edit kept'
                : row.edited
                  ? 'Review edit'
                  : '';
          const timing =
            span(row.old) === span(row.next)
              ? info(span(x) + ' · Same time')
              : '<div class="timingPair">' + info('Was ' + span(row.old)) + info('Now ' + span(row.next)) + '</div>';
          return (
            '<div class="timingItem ' +
            x.mode +
            '"><div class="between"><b>' +
            slotName(x) +
            ' · ' +
            level(x) +
            '</b>' +
            (kind ? '<span class="' + (row.kept ? 'kept' : '') + '">' + kind + '</span>' : '') +
            '</div>' +
            timing +
            '</div>'
          );
        })
        .join('');
    }
    function reviewBody(r, full = false, changed = false) {
      const message =
        r.held && r.wake === r.from ? r.message : r.held ? 'Using ' + r.source.toLowerCase() + ' instead.' : '';
      const detail = retained(r);
      const skip = r.rows.find(row => row.kept && row.next?.mode === 'pause');
      return (
        '<div class="timeReview"><div class="between"><b>' +
        timeDelta(r) +
        '</b>' +
        info('Alarm ' + (r.alarm == null ? 'off' : hm(r.alarm))) +
        '</div>' +
        reviewTable(r) +
        (detail ? '<b class="' + (r.issue ? 'warn' : 'kept') + '">' + detail + '</b>' : '') +
        (skip && !full ? info('0% fan · ' + hm(skip.next.at) + '–' + hm(skip.next.until)) : '') +
        (message ? info(esc(message)) : '') +
        '</div>' +
        (r.issue && !changed ? note('Review before starting', esc(r.issue), 'warn') : '') +
        (full && r.rows.length ? '<div class="timingList">' + reviewRows(r) + '</div>' : '')
      );
    }
    function alarmProjection(f, change) {
      const t = f.enabled ? f.time : null;
      if (!change.before) return '';
      const r = changeSummary(change, t);
      if (!s.run && r.held && r.from === r.wake) r.message = 'Using ' + r.source.toLowerCase() + '.';
      return reviewBody(r);
    }
    function comparisonView() {
      const p = plan(),
        r = currentReview(p);
      const changed = !!(r && ((r.signature && r.signature !== reviewSignature(p)) || p.temp || r.cap !== quietNow(p)));
      const stale = changed ? note('Updated since the alarm moved', 'Rehearse shows the latest programme.') : '';
      const skip = nextSilent(p),
        from = skip ? Math.max(skip.at, s.now) : null;
      const see = p.missing?.length
        ? btn('missingEdits', 'Review missing edits', 'soft full')
        : p.error
          ? ''
          : btn(
              'rehearse' + (from == null ? '' : ':' + from),
              icon('ramp') + (from == null ? 'Rehearse current plan' : 'Rehearse 0% at ' + hm(from)),
              'soft full'
            );
      return [
        'What changed?',
        stale +
          see +
          (r
            ? info((changed ? 'Earlier plan at alarm update' : 'Last alarm update') + ' · ' + dh(r.at)) +
              reviewBody(r, true, changed)
            : info('Move the sample alarm to compare the wake and Off times.')) +
          (priorWake() ? btn('restoreWake', 'Keep ' + hm(r.from) + ' for this night', 'soft full') : '') +
          btn('alarmSheet', 'Change sample alarm', 'outline full'),
      ];
    }
    function missingEditsView() {
      const p = plan();
      if (s.run || !p.missing?.length) return ['Review edits', info('All edits fit the current plan.')];
      const rows = p.missing
        .map(k => {
          const part = k.match(/^(start|mid|wake|after)([0-9]+)/),
            e = p.edits[k];
          const label = part ? phaseNames[part[1]] + ' ' + (Number(part[2]) + 1) : 'Step';
          return metric(
            label,
            e.paused
              ? 'No airflow · 0%'
              : [e.f ? e.f + '% fan' : '', e.t ? temp(e.t) : ''].filter(Boolean).join(' · ') || 'Edited'
          );
        })
        .join('');
      return [
        'Review missing edits',
        note(
          'Wake at ' + hm(p.wake) + ' leaves too little time',
          'Choose a later wake to keep these edits. Starting is on hold.',
          'warn'
        ) +
          rows +
          btn(p.source === 'Phone alarm' ? 'alarmSheet' : 'setNight', 'Adjust wake time', 'solid full') +
          info('You can also remove only the edits listed above. Other steps and your saved profile stay unchanged.') +
          btn('acceptShorter', 'Remove missing edits', 'danger full'),
      ];
    }
    Object.assign(sheetMap, {
      missingEdits: missingEditsView,
      rehearse: rehearseView,
      whatChanged: comparisonView,
    });
    Object.assign(handlers, {
      rehearse(at) {
        const p = plan();
        if (p.type !== 'night' || p.error) return tip('Review the night before rehearsing.');
        const from = firstRehearsalTime(p);
        show('rehearse', {
          plan: p,
          at: Number.isFinite(+at) ? clamp(+at, from, p.end) : from,
        });
      },
      missingEdits() {
        const p = plan();
        if (s.run || !p.missing?.length) return;
        show('missingEdits', {
          signature: reviewSignature(p),
        });
      },
      acceptShorter() {
        const p = plan();
        if (s.run || !p.missing?.length || reviewSignature(p) !== ui.form.signature)
          return showError('Review the updated plan first.');
        for (const key of p.missing) delete s.edits[key];
        closeSheet();
        ui.scrollPage = 0;
        tip('Shorter plan ready · saved profile unchanged');
      },
      seek: seekRehearsal,
      whatChanged() {
        show('whatChanged');
      },
    });
    // === Starting, resuming and resolving overlaps ===
    function heldWakeCard(p) {
      const c = heldAlarm();
      if (!c) return alarmNotice(p);
      const why = !online()
        ? 'Reconnect to review the change.'
        : !reporting()
          ? 'Confirm the programme timer to review.'
          : p.temp
            ? 'Review after the temporary action.'
            : c.canApply
              ? 'Your earlier wake is still running.'
              : 'Keep the current programme.';
      return card(
        'Alarm moved to ' + hm(c.h.t),
        info('BedJet wake ' + hm(c.h.wake) + ' · ' + why) +
          btn('pendingWake', c.canApply ? 'Review new wake' : 'View timing', 'soft full')
      );
    }
    function pendingSheet(f) {
      const c = heldAlarm();
      if (!c) return ['Wake updated', info('No outstanding alarm change.'), ''];
      const stale = f.token !== c.token;
      return [
        'Review alarm change',
        info('Received at ' + hm(c.h.at) + ' · ' + esc(device().name)) +
          reviewBody(c.summary) +
          (stale
            ? btn('pendingWake', 'Review latest change', 'soft full')
            : (c.canApply
                ? btn('usePending', 'Use ' + hm(c.summary.wake) + ' wake', 'solid full')
                : !online()
                  ? btn('connect', 'Reconnect', 'outline full')
                  : !reporting()
                    ? btn('freshRead', 'Check current timer', 'outline full')
                    : '') + btn('keepPending', 'Keep ' + hm(c.h.wake) + ' wake', 'outline full')) +
          (c.canApply ? summary('Compare changed steps', reviewRows(c.summary)) : '') +
          info('Your sample phone alarm stays at ' + hm(c.h.t) + '. This choice only affects the BedJet programme.'),
      ];
    }
    function resumeCard() {
      const offer = remainingOffer();
      if (!offer) return '';
      const { r, x, until, left } = offer,
        nap = r.type === 'nap';
      const muted = x.mode === 'pause',
        next = nextOutput(r, x);
      const line = muted
        ? (x.spent ? 'Turbo won’t repeat. ' : '') +
          (next ? 'Airflow resumes at ' + hm(next.at) + ' · ' + level(next) : 'No airflow until Off.')
        : level(x) + ' until ' + hm(x.until) + '.';
      const detail = s.manual
        ? 'Finish the current mode before returning.'
        : !reporting()
          ? 'Confirm standby on this BedJet first.'
          : line;
      return card(
        nap ? 'Nap stopped' : 'Night stopped',
        metric('Resume before', hm(until) + ' · ' + duration(left)) +
          info(esc(r.name) + ' · Wake ' + hm(r.wake) + ' · Edits kept') +
          info(detail) +
          btns(
            btn('resume', nap ? 'Resume nap' : 'Resume night', 'soft', offIf(!!s.manual || !reporting() || !!queue)),
            btn('dismissResume', 'Dismiss', 'ghost')
          )
      );
    }
    function alternativeTimes(f, p, trialPlan) {
      if (!trialPlan.error || !Number.isFinite(trialPlan.wake) || (f.narrow && f.low >= f.high)) return '';
      const alternatives = nearestWakes(p, s.now, trialPlan.wake, p.id === chosen().id ? s.edits : {}, pendingLimit(p));
      if (!alternatives.length) return '';
      return (
        heading('Nearby times that fit') +
        alternatives
          .map(x =>
            btn(
              'suggestWake:' + tod(x.wake),
              'Wake ' +
                dh(x.wake) +
                info(duration(x.wake - s.now) + ' · ' + x.stages.length + ' steps · Off ' + hm(x.end)),
              'item full'
            )
          )
          .join('') +
        info('Choose a time to preview it. Your profile and sample alarm stay unchanged.')
      );
    }
    Object.assign(sheetMap, {
      pendingWake: pendingSheet,
    });
    Object.assign(handlers, {
      pendingWake() {
        const c = heldAlarm();
        if (c)
          show('pendingWake', {
            token: c.token,
          });
      },
      usePending() {
        if (!showError(applyHeldAlarm(ui.form.token))) {
          closeSheet();
          tip('Wake updated · ' + hm(s.run.wake));
        }
      },
      keepPending() {
        const c = heldAlarm();
        if (!c || ui.form.token !== c.token) return showError('Review the latest wake first.');
        delete s.run.pendingWake;
        const detail = 'Kept ' + hm(s.run.wake) + ' wake';
        if (s.run.alarmReview) s.run.alarmReview.message = detail + '. Phone alarm stays at ' + hm(s.alarm) + '.';
        log(detail);
        s.run.events.push({
          at: s.now,
          detail,
        });
        closeSheet();
        tip(detail);
      },
      suggestWake(t) {
        ui.form.kind = 'fixed';
        ui.form.until = +t;
        ui.form.suggested = true;
        ui.scrollSheet = 0;
      },
    });
    function startSheet(a) {
      const next = projectedStarts(a);
      const label =
        a.rule === 'fixed' ? 'Fixed times use the start date.' : 'The day selected is the night before wake.';
      return [
        'Next seven days',
        info(label + ' This preview reuses the sample alarm and current charging state.') +
          (next.length
            ? next
                .map(n =>
                  card(
                    date(n.at),
                    metric('Starts', dh(n.at)) +
                      metric('Wake', dh(n.wake)) +
                      (n.reason
                        ? note('Would skip', esc(n.reason), 'warn')
                        : n.occupiedUntil
                          ? note(
                              'Would skip · already running',
                              'The BedJet is busy until ' + dh(n.occupiedUntil) + '.',
                              'warn'
                            )
                          : metric('Off', dh(n.p.end)) + info(n.source)) +
                      info('Uses ' + days[n.weekday] + (n.custom ? '’s custom time' : '’s usual time'))
                  )
                )
                .join('')
            : note('No starts selected')) +
          (next.length ? delayPreview(next) : '') +
          btn('close', 'Done', 'outline full'),
      ];
    }
    function napClashView(f) {
      const items = clashItems(f.c),
        multiple = items.length > 1;
      return [
        'These times overlap',
        note(
          'Only one programme can run',
          multiple
            ? 'This nap overlaps ' + items.length + ' Auto-starts on ' + esc(device().name) + '.'
            : esc(device().name) + ' has two starts in the same time window.',
          'warn'
        ) +
          card('Quick nap', metric('Starts', dh(f.at)) + metric('Off', dh(f.end))) +
          items
            .map(c => card('Auto-start · ' + esc(c.p.name), metric('Starts', dh(c.at)) + metric('Off', dh(c.p.end))))
            .join('') +
          btn(
            'skipForTicket',
            (f.auto ? 'Save schedule' : 'Schedule nap') +
              ' and skip ' +
              (items.length === 2
                ? 'both starts'
                : multiple
                  ? 'all ' + items.length + ' starts'
                  : f.auto
                    ? 'this start'
                    : 'this Auto-start'),
            'soft full'
          ) +
          btn('close', f.auto ? 'Keep the existing plans' : 'Choose another time', 'outline full') +
          info(
            multiple
              ? 'Only the listed starts will be skipped. Cancelling the nap releases any remaining skips.'
              : 'Only this occurrence will be skipped. Cancelling the nap beforehand removes its skip.'
          ),
      ];
    }
    function autoClash(a) {
      const t = s.ticket;
      if (!t || needsReview()) return null;
      const p = napPlan(scheduledSettings(t), t.at),
        c = napConflict(t.at, p, a);
      if (!c || allNapSkips(a, c)) return null;
      return {
        c,
        at: t.at,
        end: p.end,
        token: collisionToken(t.at, p, c),
        auto: true,
      };
    }
    function chooseAuto() {
      const candidate = {
        ...copy(ui.auto),
        device: s.device,
        configured: true,
      };
      const clash = autoClash(candidate);
      if (clash) return show('napClash', clash);
      saveAutoChoice(candidate);
    }
    function saveAutoChoice(a) {
      s.auto = a;
      checkAutoReminder(autoPlan());
      tip(s.auto.enabled ? 'Auto-start saved in simulator' : 'Auto-start off');
      ui.auto = copy(s.auto);
      ui.scrollPage = 0;
    }
    function chooseNap() {
      const at = ticketStart(),
        p = napDraftPlan(),
        c = napConflict(at, p);
      if (showError(at <= s.now ? 'Select a new start time.' : p.error)) return;
      if (c)
        return show('napClash', {
          at,
          end: p.end,
          c,
          token: collisionToken(at, p, c),
          draft: JSON.stringify(ui.nap),
        });
      if (!showError(saveTicketDraft(at))) tip('Scheduled · ' + ticketName());
    }
    function clashNotice(at, p) {
      const c = napConflict(at, p);
      if (!c) return '';
      if (c.others.length) {
        const list = clashItems(c)
          .map(x => dh(x.at))
          .join(' · ');
        return allNapSkips(s.auto, c)
          ? note('Auto-starts skipped for this nap', list)
          : note(
              'Overlaps ' + (c.others.length + 1) + ' Auto-starts',
              list + '. Review each start before scheduling.',
              'warn'
            );
      }
      return skipsForNap(s.auto, c)
        ? note('Auto-start skipped for this nap', dh(c.at) + ' · Your other nights are unchanged.')
        : note(
            'Overlaps Auto-start at ' + dh(c.at),
            'Choose another time or review a one-off skip when you schedule.',
            'warn'
          );
    }
    function deliveryLog() {
      const rows = s.deliveryHistory || [];
      if (!rows.length) return '';
      return card(
        'Recent deliveries',
        rows
          .slice(0, 4)
          .map(row =>
            note(
              esc(row.label),
              'Due ' +
                date(row.due) +
                ' · ' +
                hm(row.due) +
                ' · ' +
                esc(s.devices[row.device]?.name || 'Previous BedJet'),
              row.reason ? 'warn' : 'ok'
            )
          )
          .join('') + info('Up to four recent results. A skipped nap never retries.')
      );
    }
    function ticketChanges() {
      if (!needsReview()) return '';
      return card(
        'What changed',
        describeTicket()
          .map(x =>
            line('<b>' + esc(x.label) + '</b>' + info('Saved · ' + esc(x.before)) + info('Now · ' + esc(x.now)))
          )
          .join('')
      );
    }
    function sequenceAdvice(p) {
      const plan = presetPlan(p);
      if (!p.steps.length || !plan.error) return '';
      const fix = suggestedSequenceFix(p.steps);
      return (
        note('Check this sequence', plan.error, 'warn') +
        (fix ? btn('shortenSequence', 'Preview ' + duration(sum(fix, x => x.d)) + ' sequence', 'soft full') : '')
      );
    }
    function napAdvice(n) {
      const fix = suggestedNapFix(n);
      if (!fix) return '';
      const p = napPlan(fix);
      return btn(
        'shortenNap',
        'Preview ' +
          duration(p.wake - p.start) +
          ' nap' +
          info(p.stages.map(x => niceMode(x) + ' ' + duration(x.d)).join(' · ')),
        'soft full'
      );
    }
    Object.assign(sheetMap, {
      startWeek: () => startSheet(ui.auto || s.auto),
      napClash: napClashView,
    });
    Object.assign(handlers, {
      startWeek() {
        show('startWeek');
      },
      skipForTicket() {
        const f = ui.form,
          at = f.auto ? s.ticket?.at : ticketStart(),
          p = f.auto ? napPlan(scheduledSettings(), at) : napDraftPlan(),
          a = f.auto
            ? {
                ...copy(ui.auto),
                device: s.device,
                configured: true,
              }
            : s.auto,
          c = napConflict(at, p, a);
        if (
          !c ||
          (!f.auto && f.draft !== JSON.stringify(ui.nap)) ||
          f.token !== collisionToken(at, p, c) ||
          at <= s.now
        )
          return showError('These times changed. Review the two starts again.');
        if (f.auto) {
          saveNapSkips(c, at);
          s.ticket.skips = napGrant(c);
          closeSheet();
          saveAutoChoice(a);
        } else if (!showError(saveTicketDraft(at, napGrant(c)))) {
          closeSheet();
          tip(
            c.others.length
              ? 'Nap saved · ' + clashItems(c).length + ' starts skipped'
              : 'Nap saved · one Auto-start skipped'
          );
        }
      },
      shortenNap() {
        const n = suggestedNapFix(ui.nap);
        if (n) {
          ui.nap = n;
          syncNapDraft(true);
          tip('Preview updated · save when ready');
        }
      },
      shortenSequence() {
        const xs = suggestedSequenceFix(ui.preset.steps);
        if (xs) {
          ui.preset.steps = xs;
          tip('Preview updated · save when ready');
        }
      },
    });
    // === Comfort ===
    function preflightSheet(inline = false) {
      const p = plan(),
        n = (quietNow(p), autoPlan()),
        slot = device().slots[s.slot - 1],
        muted = p.stages.filter(x => x.mode === 'pause');
      const issue =
        p.error ||
        (!online()
          ? 'Reconnect the selected BedJet to start.'
          : !reporting()
            ? 'Check the latest reading first.'
            : s.run || s.manual || queue
              ? 'The BedJet is busy.'
              : p.needsWake
                ? 'Check the fallback wake before starting.'
                : '');
      const overlap = s.ticket && s.ticket.at < p.end;
      return [
        'Check tonight',
        note(
          issue ? 'Check before starting' : 'Ready to start',
          issue || esc(p.name) + ' · ' + duration(p.wake - s.now) + ' to wake',
          issue ? 'warn' : 'ok'
        ) +
          metric('BedJet', esc(device().name) + ' · ' + (online() ? 'Connected' : 'Offline')) +
          metric('Programme slot', s.slot + ' · ' + (slot ? esc(slot.name) : 'Empty')) +
          (inline === true ? '' : metric(esc(p.source), dh(p.wake)) + metric('Planned Off', dh(p.end))) +
          (muted.length
            ? card('0% fan', muted.map(x => metric(slotName(x), hm(x.at) + '–' + hm(x.until))).join(''))
            : info('No silent steps.')) +
          (s.auto.enabled && n.at < p.end && !n.reason
            ? note('Auto-start is also set for ' + dh(n.at), 'It will skip if the BedJet is busy.', 'warn')
            : '') +
          (overlap
            ? note('Scheduled nap at ' + dh(s.ticket.at), 'Starting this night will invalidate that nap.', 'warn')
            : '') +
          (!online()
            ? btn(inline === true ? 'connect' : 'checkConnection', 'Reconnect and check', 'soft full')
            : !reporting()
              ? btn('freshRead', 'Read timer again', 'soft full')
              : '') +
          (inline === true
            ? ''
            : (!s.run && !s.manual ? btn('setNight', 'Edit tonight', 'outline full') : '') +
              btn('close', 'Back to Tonight', 'ghost full')),
      ];
    }
    function silentWarning(r, d) {
      const conflict = firstSilentConflict(r, s.now, s.now + d);
      return conflict
        ? note(
            'Overlaps 0% fan',
            duration(conflict.length) + ' of planned silence would have airflow. Review before continuing.',
            'warn'
          )
        : '';
    }
    function tryTemporary(r, steps) {
      const overlap = firstSilentConflict(r, s.now, steps.at(-1).until);
      if (!overlap) return !showError(enterTemporary(r, steps));
      const token = grantKey(r, steps);
      show('silenceChoice', {
        steps: copy(steps),
        overlap,
        token,
      });
      return false;
    }
    function silenceSheet(f) {
      const o = f.overlap,
        x = f.steps[0],
        before = o.before,
        canShorten = before && f.steps.length === 1 && x.mode !== 'turbo' && !temporaryIssue(s.run, before);
      return [
        'Keep the silent step?',
        note(
          '0% fan from ' + hm(o.first.at) + ' to ' + hm(o.first.until),
          'The temporary action covers ' + duration(o.length) + ' of planned silence.',
          'warn'
        ) +
          (canShorten
            ? btn(
                'confirmTemporary:short',
                names[x.mode] + ' for ' + duration(before) + ' · stop at ' + hm(o.start),
                'solid full'
              )
            : '') +
          btn('close', 'Leave the night unchanged', canShorten ? 'outline full' : 'solid full') +
          btn('confirmTemporary:all', 'Allow airflow until ' + hm(f.steps.at(-1).until), 'danger full') +
          info('This decision applies once. Scheduled steps keep their times.'),
      ];
    }
    function liveCompare(f) {
      const x = s.manual,
        d = device().draft,
        ok = x?.mode === 'cool' && x.verified && online() && !changingFan && f.key === liveKey();
      if (!ok)
        return [
          'Compare Cool',
          note('Wait for a matching Cool reading', 'No draft was changed.', 'warn') +
            btn('close', 'Go back', 'outline full'),
        ];
      return [
        'Compare Cool',
        card(
          'Live · ' + esc(device().name),
          metric('Controls', level(x)) + metric('Time remaining', duration(x.end - s.now)) + metric('Off', hm(x.end))
        ) +
          card('Unsent draft', metric('Controls', level(d)) + metric('Duration', duration(d.d))) +
          btn('copyLive', 'Copy current values to draft', 'solid full') +
          info('This copies the remaining time once. The Cool tile and the current timer stay unchanged.'),
      ];
    }
    function roomComparison(f) {
      const busy = !!(s.run || s.manual || queue || changingFan),
        onlineState = online();
      return [
        'Choose a room',
        s.devices
          .map((unit, i) => {
            const current = s.device === i;
            const sub = [];
            if (s.auto.enabled && s.auto.device === i) sub.push('Auto-start');
            if (s.ticket?.device === i) sub.push('Scheduled nap');
            return card(
              esc(unit.name),
              metric('Cool draft', temp(unit.draft.t) + ' · ' + unit.draft.f + '%') +
                metric('Duration', duration(unit.draft.d)) +
                (sub.length ? info(sub.join(' · ')) : '') +
                (current
                  ? info(onlineState ? 'Selected · connected' : 'Selected · reconnect to control')
                  : btn('useRoom:' + i, 'Select ' + esc(unit.name), 'soft full', offIf(busy || !unit.known)))
            );
          })
          .join('') +
          (busy
            ? note(
                'Finish this run first',
                'You can compare rooms while something is running. Switching is on hold.',
                'warn'
              )
            : info(
                'Changing the selected room clears one-night edits and Resume. Existing automatic starts stay with their original unit.'
              )),
      ];
    }
    function timerExtras(f, x, n, limit) {
      if (!s.manual?.verified || !online()) return '';
      const old = s.manual.end - s.now,
        newVal = f.kind === 'at' ? n : f.d;
      return (
        '<div class="timerBumps">' +
        btn('bumpTimer:down', '−5 min', 'soft', offIf(newVal <= 5)) +
        btn('bumpTimer:reset', 'Reset', 'ghost', offIf(newVal === old)) +
        btn('bumpTimer:up', '+5 min', 'soft', offIf(newVal + 5 > limit)) +
        '</div>' +
        (newVal !== old ? metric('Current Off', dh(s.manual.end)) : '')
      );
    }
    function statusReceipt() {
      const v = s.manual,
        m = v?.verified ? 'Confirmed' : v ? 'Unverified' : 'No active manual mode';
      return [
        'Support summary',
        note(
          'Private preview',
          'Only the text below will be copied. No device name, alarm time, command log or notes are included.'
        ) +
          '<pre class="code" id="safeStatus">' +
          esc(supportText()) +
          '</pre>' +
          btn('copyStatus', icon('copy') + 'Copy text', 'solid full') +
          copyFallback('safeText', supportText()) +
          info('Timer · ' + m + '. You decide where to share the text.'),
      ];
    }
    function supportText() {
      const m = s.manual,
        mode = m?.mode || 'none',
        action = m?.verified ? 'confirmed' : m ? 'unconfirmed' : 'inactive';
      return [
        'Nocturne web simulation',
        'Connection · ' + (online() ? 'connected' : 'unavailable'),
        'Manual mode · ' + (modes.includes(mode) ? names[mode] : 'none'),
        'Timer · ' + action,
        ...(m
          ? [
              'Requested duration · ' + (Number.isInteger(m.d) ? duration(m.d) : 'unknown'),
              'Reading · ' +
                (m.check?.rep?.order <= m.check?.req?.order
                  ? 'before the timer request'
                  : !m.check?.rep
                    ? 'none'
                    : m.verified
                      ? 'matched'
                      : 'needs review'),
            ]
          : []),
        'Programme · ' + (s.run?.untracked ? 'tracking stopped' : s.run ? 'running' : 'none'),
      ].join('\n');
    }
    Object.assign(screenMap, {
      bedside,
    });
    Object.assign(sheetMap, {
      preflight: preflightSheet,
      silenceChoice: silenceSheet,
      liveCompare,
      compareDevices: roomComparison,
      supportNote: statusReceipt,
    });
    Object.assign(handlers, {
      preflight() {
        show('preflight');
      },
      checkConnection() {
        handlers.connect();
        if (online()) show('preflight');
      },
      confirmTemporary(how) {
        const f = ui.form,
          r = s.run;
        if (!r || grantKey(r, f.steps) !== f.token)
          return showError('The night changed. Review the temporary action again.');
        let steps = f.steps;
        if (how === 'short') {
          const x = steps[0];
          if (x.mode === 'turbo' || steps.length !== 1 || f.overlap.before < 1)
            return showError('Keep the existing night.');
          steps = [
            {
              ...x,
              d: f.overlap.before,
              until: f.overlap.start,
            },
          ];
        }
        if (!showError(enterTemporary(r, steps, how === 'all' ? f.token : null))) goTab('tonight');
      },
      liveCompare() {
        show('liveCompare', {
          key: liveKey(),
        });
      },
      copyLive() {
        if (!showError(draftFromLive(ui.form.key))) {
          closeSheet();
          tip('Copied to draft · timer unchanged');
        }
      },
      compareDevices() {
        show('compareDevices', {
          device: s.device,
          session: s.session,
        });
      },
      useRoom(n) {
        if (
          s.run ||
          s.manual ||
          queue ||
          changingFan ||
          s.device !== ui.form.device ||
          s.session !== ui.form.session ||
          !s.devices[n]?.known
        )
          return showError('Check the selected BedJet again.');
        fields.deviceSwitch(+n);
        closeSheet();
        tip('Selected ' + device().name + ' · nothing sent');
      },
      bumpTimer(dir) {
        const f = ui.form,
          x = s.manual;
        if (!x?.verified || !online() || f.live !== liveKey()) return showError('Review the current timer.');
        const old = f.kind === 'at' ? nextAt(s.now, f.until) - s.now : f.d;
        const val = dir === 'reset' ? x.end - s.now : old + (dir === 'up' ? 5 : -5);
        if (val < 1 || val > maxTime(x.mode, x.t, x.f)) return showError('Choose a duration within this mode’s limit.');
        f.kind = 'minutes';
        f.d = val;
        f.until = tod(s.now + val);
      },
      bedside() {
        changePage('bedside');
      },
      supportNote() {
        show('supportNote');
      },
      copyStatus() {
        copyTextLocal(by('safeStatus').textContent, 'safeText');
      },
    });
    // === Editor navigation, search and restore differences ===
    // Work-in-progress profiles stay in this tab. Do not include them in backups.
    const dirtyEditor = () =>
      ui.page === 'editor' && ui.editor && ui.editorStart && JSON.stringify(ui.editor) !== ui.editorStart;
    function editorCheckpoint() {
      ui.editorStart = JSON.stringify(ui.editor);
      ui.sourceProfile = JSON.stringify(findProfile(ui.editor.id) || null);
    }
    function confirmLeaveEditor(next, tab = false) {
      if (discardNapDialog(next, tab)) return true;
      if (!dirtyEditor()) return false;
      show('unsaved', {
        next,
        tab,
      });
      return true;
    }
    function draftNotice() {
      const drafts = Object.values(ui.drafts || {});
      if (!drafts.length) return '';
      return card(
        'Unfinished profiles',
        info('Only in this open tab. Saved profiles are unchanged.') +
          drafts
            .map(d =>
              jump(
                'restoreDraft:' + d.p.id,
                'edit',
                esc(d.p.name) || 'Untitled profile',
                d.day == null ? 'Continue editing' : 'For ' + days[d.day]
              )
            )
            .join('')
      );
    }
    function draftSheet() {
      return [
        'Unsaved changes',
        note(
          esc(ui.editor.name) || 'Untitled profile',
          'The saved programme is unchanged. Keep the draft in this tab to return to it from Profiles.'
        ) +
          btn('close', 'Keep editing', 'solid full') +
          btn('leaveEditor:later', 'Keep draft and leave', 'outline full') +
          btn('leaveEditor:discard', 'Discard draft', 'danger full'),
      ];
    }
    function compareBlocks(before, after) {
      const lines = [],
        a = before,
        b = after;
      const diff = (label, x, y) => {
        if (x !== y)
          lines.push({
            label,
            x,
            y,
          });
      };
      diff('Name', a.name, b.name);
      diff('Bedtime', hm(a.bed), hm(b.bed));
      diff('Usual wake', hm(a.usual), hm(b.usual));
      diff('Phone alarm', a.alarm ? 'Follow' : 'Ignore', b.alarm ? 'Follow' : 'Ignore');
      diff('Lock wake', a.protect ? 'On' : 'Off', b.protect ? 'On' : 'Off');
      diff('Alarm window', a.guarded ? 'Limited' : 'Open', b.guarded ? 'Limited' : 'Open');
      diff('Fan range', a.min + '–' + a.max + '%', b.min + '–' + b.max + '%');
      diff('Temperature range', temp(a.tmin) + '–' + temp(a.tmax), temp(b.tmin) + '–' + temp(b.tmax));
      const segment = x => (x ? level(x) + ' · ' + duration(x.d) : '—');
      for (const key of ['start', 'wake', 'after'])
        for (let n = 0; n < Math.max(a[key].length, b[key].length); n++)
          diff(phaseNames[key] + ' ' + (n + 1), segment(a[key][n]), segment(b[key][n]));
      diff('Middle', names[a.mid.mode], names[b.mid.mode]);
      diff('Middle fan', a.mid.f + '% to ' + a.mid.to + '%', b.mid.f + '% to ' + b.mid.to + '%');
      diff('Middle temperature', temp(a.mid.t) + ' to ' + temp(a.mid.tTo), temp(b.mid.t) + ' to ' + temp(b.mid.tTo));
      diff('Ramp steps', a.mid.steps, b.mid.steps);
      diff('Repeat Turbo', a.repeat ? 'On' : 'Off', b.repeat ? 'On' : 'Off');
      const quiet = m =>
        m.quiet ? m.quietFan + '% · ' + duration(m.settle) + ' settling · ' + duration(m.rise) + ' wake' : 'Off';
      diff('Quiet middle', quiet(a.mid), quiet(b.mid));
      const plan = p => compile(p, p.bed, nextAt(p.bed, p.usual));
      const x = plan(a),
        y = plan(b);
      diff('Planned Off', hm(x.end), hm(y.end));
      return lines;
    }
    const diffRows = xs =>
      xs
        .map(
          ({ label, x, y }) =>
            '<div class="reviewDelta"><b>' +
            esc(label) +
            '</b><div>' +
            info('Current') +
            esc(x) +
            '</div><div>' +
            info('Proposed') +
            esc(y) +
            '</div></div>'
        )
        .join('');
    function profileDifference() {
      const p = ui.editor,
        old = findProfile(p.id);
      if (!old) return ['New profile', info('This creates a separate profile.')];
      const plan = compile(p, p.bed, nextAt(p.bed, p.usual)),
        lines = compareBlocks(old, p),
        d = ui.fromDay;
      return [
        'Compare profile',
        note(esc(old.name), esc(impact(old))) +
          (lines.length ? diffRows(lines) : info('No change to the controls.')) +
          (plan.error ? note('Check the plan', esc(plan.error), 'warn') : '') +
          (d != null
            ? btn('saveCopy', 'Save copy for ' + days[d] + 's', 'solid full', offIf(plan.error || !p.name.trim())) +
              info('Only ' + days[d] + ' changes. Auto-start and all other days stay as they are.')
            : '') +
          btn('close', 'Back to editing', 'outline full'),
      ];
    }
    function weekStamp() {
      return JSON.stringify([
        s.device,
        s.revision,
        s.weekly,
        s.profiles.map(p => p.id),
        s.fallback,
        chosen().id,
        s.edits,
        s.quietPlan,
        s.draftReview,
        day(s.now - 720),
      ]);
    }
    function weekSheet(f) {
      const p = profileOn(f.from),
        targets = f.to;
      const current = days
        .map((d, i) =>
          i === f.from
            ? ''
            : toggle(
                'week.' + i,
                d,
                targets.includes(i),
                profileOn(i).name === p.name ? 'Already ' + esc(p.name) : esc(profileOn(i).name) + ' to ' + esc(p.name)
              )
        )
        .join('');
      const changed = targets.filter(i => s.weekly[i] !== p.id),
        tonight = dow(s.now - 720);
      return [
        'Copy ' + days[f.from],
        note(
          esc(p.name),
          'Assign this saved profile to other evenings. Editing a shared profile later affects every linked day.'
        ) +
          btns(
            btn('weekGroup:work', 'Weekdays', 'soft'),
            btn('weekGroup:weekend', 'Weekend', 'soft'),
            btn('weekGroup:none', 'Clear', 'ghost')
          ) +
          current +
          info('Auto-start keeps its own profile.') +
          (changed.includes(tonight) && !s.profileId && Object.keys(s.edits).length
            ? note(
                'Tonight is affected',
                'Changing tonight’s profile clears one-night step edits. Undo is available while the plan stays unchanged.',
                'warn'
              )
            : '') +
          btn(
            'confirmWeek',
            'Apply to ' + changed.length + (changed.length === 1 ? ' evening' : ' evenings'),
            'solid full',
            offIf(!changed.length)
          ),
      ];
    }
    function weekUndoButton() {
      const u = ui.weekUndo;
      return u && u.token === weekStamp() ? btn('undoWeek', 'Undo last assignment', 'soft full') : '';
    }
    for (let i = 0; i < 7; i++)
      fields['week.' + i] = v => {
        let f = ui.form;
        f.to = v ? [...new Set([...f.to, i])] : f.to.filter(x => x !== i);
      };
    function uniquePresetName(base) {
      for (let i = 1; i <= s.presets.length + 1; i++) {
        const suffix = i === 1 ? ' (copy)' : ' (copy ' + i + ')',
          name = base.slice(0, 40 - suffix.length) + suffix;
        if (!s.presets.some(p => p.name === name)) return name;
      }
    }
    const settingsIndex = [
      ['protection', 'bell', 'Wake protection', 'alarm window wake time usual earliest latest guard day'],
      [
        'nightSettings',
        'alarm',
        'Wake and reminders',
        'alarm clocks lock bedtime recording history amount export days',
      ],
      ['auto', 'alarm', 'Auto-start', 'automatic schedule charging alarm weekly skip start times'],
      ['ticket', 'moon', 'Scheduled nap', 'nap timing start delivery jobs upcoming'],
      [
        'appearance',
        'sun',
        'Appearance',
        'theme brightness colours dark light motion animation reduce contrast readability text fan buttons celsius fahrenheit temperature degrees',
      ],
      [
        'device',
        'bt',
        'BedJet and slots',
        'room connect bluetooth pairing device lights beeps silent fan remote link programme slots firmware',
      ],
      ['notifications', 'bell', 'Notifications', 'lock screen sound silent wake buttons quick'],
      ['permissions', 'shield', 'Permissions', 'bluetooth access nearby phones exact alarms battery health'],
      ['widgets', 'box', 'Widgets', 'shortcuts home screen actions layout colour'],
      [
        'history',
        'list',
        'Night history',
        'sleep report export csv tracker feedback silent stages usage recorded activity',
      ],
      ['sleep', 'heart', 'Health Connect', 'sleep tracker watch ring data permission'],
      ['backup', 'box', 'Profiles and backups', 'backup snapshot copy export save data recovery'],
      ['restore', 'import', 'Restore a backup', 'restore recover import profile settings rollback'],
      ['setup', 'list', 'First night setup', 'getting started equipment test connection'],
      ['week', 'list', 'Weekly schedule', 'days profiles weekend default'],
      ['presets', 'remote', 'Saved presets', 'sequences custom steps boost heat'],
      ['about', 'info', 'Help and about', 'support licences diagnostics version'],
      ['@bedside', 'moon', 'Bedside view', 'dim brightness night dark screen'],
      ['@supportNote', 'share', 'Support summary', 'copy log timer issue troubleshooting help share'],
    ];
    function settingsMatches(value) {
      const parts = value.trim().toLowerCase().split(/\s+/);
      return settingsIndex.filter(x => parts.every(q => x.join(' ').toLowerCase().includes(q)));
    }
    function renderMatches(value) {
      const found = settingsMatches(value);
      return (
        info(found.length + ' results') +
        (found.length
          ? found
              .map(([key, ic, label]) =>
                jump(
                  'settingJump:' + key,
                  ic,
                  label,
                  key.startsWith('@') ? 'Open control' : key === 'presets' || key === 'week' ? 'Profiles' : 'Settings'
                )
              )
              .join('')
          : note('No matching setting', 'Try “fan”, “wake”, “backup” or “night”.'))
      );
    }
    function settingSearch() {
      return [
        'Find a setting',
        '<input type="search" class="reviewNote" id="settingSearch" placeholder="Search settings" value="' +
          esc(ui.settingSearch) +
          '" aria-label="Search settings" maxlength="60" autocomplete="off"><div class="chips">' +
          ['silent', 'alarm', 'backup'].map(x => btn('settingWord:' + x, x, '')).join('') +
          '</div><div class="stack" id="matches">' +
          renderMatches(ui.settingSearch || '') +
          '</div>',
      ];
    }
    document.addEventListener('input', e => {
      if (ui.modal === 'coverage' && e.target.dataset.field === 'f.at' && by('coverageStatus'))
        by('coverageStatus').innerHTML = coverageReadout(recordFor(ui.form.key), +e.target.value);
      if (e.target.id === 'settingSearch') {
        ui.settingSearch = e.target.value;
        by('matches').innerHTML = renderMatches(ui.settingSearch);
      }
    });
    Object.assign(sheetMap, {
      unsaved: draftSheet,
      profileCompare: profileDifference,
      copyWeek: weekSheet,
      settingSearch,
    });
    Object.assign(handlers, {
      profileCompare() {
        show('profileCompare');
      },
      leaveEditor(choice) {
        const { next, tab } = ui.form,
          p = ui.editor;
        ui.drafts ??= {};
        if (choice === 'later')
          ui.drafts[p.id] = {
            day: ui.fromDay,
            p: copy(p),
            base: ui.editorStart,
            source: ui.sourceProfile,
          };
        else delete ui.drafts[p.id];
        ui.editorStart = null;
        closeSheet();
        if (next === '@back') backPage();
        else changePage(next, tab);
        tip(choice === 'later' ? 'Draft kept in Profiles' : 'Draft discarded');
      },
      restoreDraft(id) {
        const d = ui.drafts?.[id];
        if (!d) return;
        const changed = d.source !== JSON.stringify(findProfile(id) || null);
        ui.editor = copy(d.p);
        ui.editorStart = d.base;
        ui.fromDay = d.day;
        ui.sourceProfile = d.source;
        if (changed) {
          ui.editor.id = uid();
          ui.editor.name = d.p.name.slice(0, 30) + ' (draft)';
          ui.fromDay = null;
          ui.sourceProfile = 'null';
          ui.editorStart = d.base;
          ui.priorDraft = id;
        }
        changePage('editor');
        if (changed) tip('Original changed · draft opened as a new copy');
      },
      copyWeek() {
        show('copyWeek', {
          from: ui.reviewDay,
          to: [],
          stamp: weekStamp(),
        });
      },
      weekGroup(k) {
        const f = ui.form;
        f.to = (k === 'work' ? [0, 1, 2, 3, 4] : k === 'weekend' ? [5, 6] : []).filter(x => x !== f.from);
      },
      confirmWeek() {
        const f = ui.form;
        if (f.stamp !== weekStamp()) return showError('The weekly plan changed. Review it again.');
        const old = copy({
          weekly: s.weekly,
          edits: s.edits,
          quietPlan: s.quietPlan || null,
          draftReview: s.draftReview || null,
        });
        const id = profileOn(f.from).id;
        reviseAssignments(() => f.to.forEach(i => (s.weekly[i] = id)));
        ui.weekPick = s.weekly[f.from];
        if (s.quietPlan && !sameNight(s.quietPlan)) s.quietPlan = null;
        if (s.draftReview && !sameNight(s.draftReview)) s.draftReview = null;
        ui.weekUndo = {
          old,
          token: weekStamp(),
        };
        closeSheet();
        tip('Weekly schedule updated');
      },
      undoWeek() {
        const x = ui.weekUndo;
        if (!x || x.token !== weekStamp()) return tip('The plan has changed. Review your current schedule.');
        Object.assign(s, copy(x.old));
        ui.weekUndo = null;
        ui.weekPick = s.weekly[ui.reviewDay];
        tip('Weekly assignments restored');
      },
      cloneSequence(i) {
        const p = s.presets[+i];
        if (!p) return;
        ui.presetIndex = -1;
        ui.preset = copy(p);
        ui.preset.name = uniquePresetName(p.name);
        changePage('presetEditor');
      },
      findSetting() {
        show('settingSearch');
      },
      settingWord(q) {
        ui.settingSearch = q;
        ui.scrollSheet = true;
      },
      settingJump(key) {
        if (!settingsIndex.some(x => x[0] === key)) return;
        closeSheet();
        if (key.startsWith('@')) {
          handlers[key.slice(1)]();
          return;
        }
        openPage(key);
      },
    });
    function coverageChart(e) {
      return (
        '<div class="coverageRail" aria-hidden="true">' +
        e.breaks.map(x => '<i class="cover-' + x.kind + '" style="--part:' + x.d + '"></i>').join('') +
        '</div>'
      );
    }
    function uncertainty(r) {
      if (r?.endState !== 'unknown') return '';
      const when = r.observedStandby;
      return note(
        'Planned Off · ' + hm(r.actualEnd),
        when == null
          ? 'No matching report at the scheduled finish. Check the BedJet before relying on Off.'
          : 'Standby seen at ' + dh(when) + '. The precise stop time was not observed.',
        'warn'
      );
    }
    function coverageReadout(r, t) {
      return note(hm(t), esc(probeLabel(r, [], t).slice(8).replaceAll('\n', ' · ')));
    }
    function coverageSheet(f) {
      const r = recordFor(f.key),
        e = evidenceSpan(r);
      if (!e) return ['Reading coverage', info('Only the programme is available. No readings were recorded.')];
      const cursor = clamp(f.at, r.start, Math.max(r.start, r.actualEnd - 1));
      return [
        'Reading coverage',
        info(esc(r.name) + ' · ' + date(r.start)) +
          coverageChart(e) +
          metric('Programme span', duration(e.span)) +
          metric('Reported airflow', duration(e.active)) +
          metric('Reported 0% fan', duration(e.silent)) +
          (e.interrupted ? metric('Between runs', duration(e.interrupted)) : '') +
          metric('Without a reading', duration(e.gaps)) +
          info(
            e.interrupted
              ? 'Between runs is the time from Stop until Resume. Missing readings stay separate from scheduled silence.'
              : 'Blank time means no confirmed reading. It is never counted as 0% fan.'
          ) +
          '<div id="coverageStatus">' +
          coverageReadout(r, cursor) +
          '</div>' +
          (e.span >= 2 ? range('f.at', 'Inspect a minute', cursor, r.start, r.actualEnd - 1, 1, 'clock') : '') +
          (e.firstInterruption != null
            ? btn('coverageJump:' + e.firstInterruption, 'Between runs · ' + hm(e.firstInterruption), 'outline full')
            : '') +
          (e.firstGap != null || e.firstSilent != null
            ? btns(
                e.firstGap != null ? btn('coverageJump:' + e.firstGap, 'First gap', 'outline') : '',
                e.firstSilent != null ? btn('coverageJump:' + e.firstSilent, 'First 0%', 'soft') : ''
              )
            : '') +
          uncertainty(r),
      ];
    }
    function endNotice() {
      const r = s.records.find(x => x.endState === 'unknown' && x.device === s.device && x.observedStandby == null);
      if (!r) return '';
      return (
        uncertainty(r) + (online() && !s.run && !s.manual ? btn('freshRead', 'Check standby now', 'outline full') : '')
      );
    }
    const permissionLabel = on => (on ? 'Allowed' : 'Disabled');
    const alarmPolicyLabel = mode =>
      ({
        ask: 'Ask each night',
        always: 'Always use',
        ignore: 'Ignore',
      })[mode] || 'Ask each night';
    function protectedSettings(settings) {
      const result = restoredPreferences(settings);
      const rows = [
        ['Lock-screen Off', 'allowLock'],
        ['Sleep in CSV', 'allowedSleepExport'],
        ['Read sample alarms', 'alarmAccess'],
        ['Show sample sleep', 'health'],
      ];
      const labels = rows
        .filter(([, k]) => settings[k] != null && settings[k] !== result[k])
        .map(([name, k]) =>
          metric(name, permissionLabel(settings[k]) + ' in copy · ' + permissionLabel(result[k]) + ' here')
        );
      if (result.unnamed !== settings.unnamed)
        labels.push(
          metric('Unnamed alarms', alarmPolicyLabel(settings.unnamed) + ' → ' + alarmPolicyLabel(result.unnamed))
        );
      return labels.length ? heading('Kept on this phone') + labels.join('') : '';
    }
    function restoreDiffSheet() {
      const c = comparison(),
        settings = c.b.meta.settings;
      const names = (data, id) => data.profiles.find(p => p.id === id)?.name || 'Missing';
      const rows = [];
      const add = (label, x, y) => {
        if (x !== y)
          rows.push({
            label,
            x,
            y,
          });
      };
      if (c.full) {
        for (let i = 0; i < 7; i++)
          add(days[i], profileOn(i).name, names(settings, settings.weekly[i] || settings.fallback));
        add('Default profile', names(s, s.fallback), names(settings, settings.fallback));
        add('Usual wake', hm(s.guardUsual), hm(settings.guardUsual ?? s.guardUsual));
        add('Wake window', (s.guard || []).map(hm).join('–'), (settings.guard || []).map(hm).join('–'));
        add('Auto-start', s.auto.enabled ? 'On' : 'Off', 'Off');
        add('Programme slot', s.slot, settings.slot);
        add('Night theme', palette[s.theme][0], palette[settings.theme]?.[0] || settings.theme);
        add('History limit', s.historyDays + ' days', settings.historyDays + ' days');
        if (s.ticket) add('Scheduled nap', dh(s.ticket.at), 'Cleared');
        if (s.resume) add('Resume', dh(resumeExpiry(s.resume)), 'Cleared');
        for (const p of settings.profiles) {
          const old = findProfile(p.id);
          if (old) for (const x of compareBlocks(old, p)) add(old.name + ' · ' + x.label, x.x, x.y);
          else add('Profile', '—', p.name);
        }
        for (const p of s.profiles) if (!settings.profiles.some(x => x.id === p.id)) add('Profile', p.name, 'Removed');
      } else if (c.replace && c.old) rows.push(...compareBlocks(c.old, c.incoming));
      else add('New copy', '—', c.incoming.name);
      return [
        'Compare restore',
        note(
          c.full ? 'Settings and programmes' : 'Profile only',
          'Key changes in the selected preview copy. No settings have been applied.'
        ) +
          (c.full ? protectedSettings(settings) : '') +
          (rows.length ? diffRows(rows) : info('No other differences in the compared fields.')) +
          (s.window ? metric('Tonight’s window', s.window.map(hm).join('–') + ' kept') : '') +
          metric('Step edits', Object.keys(c.kept).length + ' kept · ' + c.dropped.length + ' cleared') +
          (c.full
            ? note(
                'Recovery',
                'A settings snapshot can bring back profiles and settings. It excludes history. Keep a full copy first if you want to recover recorded nights.'
              )
            : '') +
          btn('close', 'Return to restore', 'outline full'),
      ];
    }
    function clockHold() {
      if (!ui.hiddenClock || playing) return '';
      return (
        '<div class="holdStrip">' +
        info('Demo stopped at ' + hm(s.now) + ' when you left.') +
        ib('clearHoldNote', 'check', 'Dismiss clock note') +
        '</div>'
      );
    }
    function viewClockHint() {
      if (!playing || ui.modal === 'clock') return '';
      return info('Demo clock held at ' + hm(s.now) + ' while this panel is open.');
    }
    Object.assign(sheetMap, {
      coverage: coverageSheet,
      restoreDiff: restoreDiffSheet,
    });
    Object.assign(handlers, {
      clearHoldNote() {
        ui.hiddenClock = false;
      },
      coverage(key) {
        const r = key ? recordFor(key) : s.records[0],
          e = evidenceSpan(r);
        if (!r || !e) return tip('There are no recorded readings for this night.');
        show('coverage', {
          key: r.key,
          at: e.firstGap ?? e.firstSilent ?? r.start,
        });
      },
      coverageJump(t) {
        ui.form.at = +t;
      },
      restoreDiff() {
        show('restoreDiff');
      },
    });
    // === Manual limits, rehearsal and history details ===
    // Actions in this file run on the simulator only.
    const controlLabel = (key, v) => (key === 't' ? temp(v) : v + '%');
    sheetMap.controlLimit = f => {
      const x = s.manual,
        ready = !!x && online() && x.verified && f.live === liveKey();
      if (!ready)
        return [
          'Review the current reading',
          note('The setting changed', 'Check the Remote and try again.', 'warn') +
            btn('close', 'Back to Remote', 'solid full'),
        ];
      const { key, target, limit, minutes, alt } = f;
      return [
        'Keep your Off time',
        note(
          'No change sent',
          controlLabel(key, target) +
            ' allows up to ' +
            duration(limit) +
            '. Your timer has ' +
            duration(minutes) +
            ' left.',
          'warn'
        ) +
          metric('Current setting', controlLabel(key, x[key])) +
          metric('Off', dh(x.end)) +
          (alt != null
            ? btn('useAlternative', 'Use ' + controlLabel(key, alt) + ' until ' + hm(x.end), 'solid full') +
              info('Closest setting that keeps the same timer.')
            : '') +
          btn('close', 'Keep current settings', 'outline full') +
          btn('reviewTimer', 'Review timer instead', 'ghost full') +
          info('Changing the timer separately will never apply the rejected setting.'),
      ];
    };
    Object.assign(handlers, {
      useAlternative() {
        const f = ui.form,
          x = s.manual;
        if (ui.modal !== 'controlLimit' || !x || !online() || !x.verified || liveKey() !== f.live)
          return showError('The setting changed. Check the latest reading.');
        const next = liveAdjustment(x, f.key, f.target);
        if (!Number.isFinite(next.alt) || next.alt !== f.alt)
          return showError('The limit changed. Review the setting again.');
        closeSheet();
        fields['manual.' + f.key](next.alt);
      },
      reviewTimer() {
        if (ui.form.live !== liveKey()) return showError('The timer changed.');
        closeSheet();
        handlers.timer();
      },
      stopFanChange() {
        if (!s.manual || !changingFan || !online() || !s.manual.verified || changingFan.m !== s.manual) return;
        const m = s.manual;
        if (changingFan.remember) rememberControl(m, 'f', m.f);
        cancelFan();
        journal('Keeping current speed', s.manual.f + '% · Off ' + hm(s.manual.end));
      },
    });
    function reviewRemembered(mode) {
      const f = recallCheck(mode);
      if (!f) return askMode(device().memory[mode], 'Remembered ' + names[mode]);
      if (queue) {
        queue.intent = null;
        return tip('Wait for Off, then review the tile.');
      }
      show('recallLimit', f);
    }
    sheetMap.recallLimit = f => {
      const { x, cap, options } = f;
      const labels = {
        time: 'Keep ' + temp(x.t),
        temp: 'Keep ' + duration(x.d),
        fan: 'Lower the fan',
      };
      return [
        'Review ' + names[f.mode],
        note(
          'No mode started',
          esc(device().name) +
            ' · ' +
            level(x) +
            ' allows up to ' +
            duration(cap) +
            '. The saved timer is ' +
            duration(x.d) +
            '.',
          'warn'
        ) +
          heading('Change the saved tile') +
          Object.entries(options)
            .map(([key, item]) =>
              btn(
                'saveRecall:' + key,
                '<div><b>' + labels[key] + '</b>' + info(level(item) + ' · ' + duration(item.d)) + '</div>',
                'outline full'
              )
            )
            .join('') +
          info(
            'Saving a choice only updates the tile. Tap the mode again to start. The BedJet’s latest limits still apply.'
          ) +
          btn('close', 'Leave unchanged', 'ghost full'),
      ];
    };
    Object.assign(handlers, {
      saveRecall(choice) {
        if (ui.modal !== 'recallLimit' || showError(saveRecallChoice(ui.form, choice))) return;
        closeSheet();
        tip('Tile saved · no command sent');
      },
    });
    function checkWholeSheet(f) {
      return [
        'Check to Off',
        note(
          f.complete ? 'Every minute matched' : 'Check the differences',
          (f.preview ? 'Your night is unchanged. A copy ran from ' : 'Rehearse compared with the demo from ') +
            hm(f.from) +
            ' to ' +
            hm(f.to) +
            '.',
          f.complete ? 'ok' : 'warn'
        ) +
          metric('Demo minutes', f.matched + ' of ' + f.count) +
          metric('History minutes', f.evidence == null ? 'Tracking off' : f.evidence + ' of ' + f.count) +
          metric('Wake', hm(f.wake)) +
          metric('Off at ' + hm(f.to), f.off ? 'Confirmed in demo' : 'Unconfirmed') +
          '<div class="stack">' +
          f.groups
            .map(row => {
              const equal = row.expected === row.history && row.match;
              return (
                '<div class="runPart"><div class="between"><b>' +
                hm(row.at) +
                '–' +
                hm(row.until) +
                '</b></div>' +
                (equal
                  ? info(row.expected)
                  : metric('Rehearse', row.expected) +
                    metric('Demo', row.simulation) +
                    metric('History', row.history)) +
                '</div>'
              );
            })
            .join('') +
          '</div>' +
          (f.record ? btn('record:' + f.record, 'Inspect History', 'soft full') : '') +
          (f.preview ? btn('rehearse:' + f.cursor, 'Back to Rehearse', 'soft full') : '') +
          btn('close', 'View Tonight', 'ghost full') +
          info('A simulation. This comparison does not measure a physical BedJet.'),
      ];
    }
    sheetMap.checkWhole = checkWholeSheet;
    Object.assign(handlers, {
      verifyCopy() {
        if (ui.modal !== 'rehearse' || !canCheckPlan(ui.form.plan)) return;
        const checked = verifyDetachedNight(ui.form.plan);
        if (showError(checked.error)) return;
        show('checkWhole', {
          ...checked,
          cursor: ui.form.at,
        });
      },
    });
    function basisSheet() {
      const r = historyList(ui.days)[ui.historyPos || 0];
      if (!r || !s.health || !r.asleep) return ['Earlier nights', info('No comparable readings.')];
      const prior = earlierNights(historyList(Math.min(s.historyDays, ui.days + 14)), r);
      const nr = prior.length;
      return [
        'Earlier nights',
        metric('Selected night', date(r.start)) +
          info(
            'The comparison excludes this night and later dates. Up to seven earlier wake dates can contribute, with one complete session each.'
          ) +
          metric('Earlier nights only', nr ? duration(avg(prior, x => x.asleep)) : '—') +
          info('Average time asleep · ' + nr + ' nights') +
          metric('With sleep stages', prior.filter(x => sleepPieces(x).length).length + ' of ' + nr) +
          prior
            .map(x => metric(date(x.start), duration(x.asleep) + (sleepPieces(x).length ? '' : ' · Totals only')))
            .join('') +
          btn('close', 'Back to History', 'outline full'),
      ];
    }
    sheetMap.compareBasis = basisSheet;
    handlers.compareBasis = () => show('compareBasis');
    sheetMap.retainOnce = f => {
      const offer = priorWake();
      if (!offer || offer.token !== f.token)
        return [
          'Wake changed',
          note('Check the current night', 'Reopen the comparison to see which times are still available.', 'warn'),
        ];
      const p = offer.change.after,
        r = s.run,
        skip = nextSilent(p);
      return [
        'Keep the previous wake?',
        note(
          'BedJet only',
          'The phone alarm stays at ' +
            hm(s.alarm) +
            '. Further alarm changes will leave this night fixed at ' +
            hm(p.wake) +
            '.'
        ) +
          metric('Wake', hm(r.wake) + ' → ' + hm(p.wake)) +
          metric('Off', hm(r.end) + ' → ' + hm(p.end)) +
          (skip ? metric('No airflow', hm(skip.at) + '–' + hm(skip.until)) : '') +
          btn('retainOnce', 'Fix this night at ' + hm(p.wake), 'solid full') +
          btn('close', 'Keep following the alarm', 'outline full'),
      ];
    };
    Object.assign(handlers, {
      restoreWake() {
        const offer = priorWake();
        if (!offer) return showError('This wake is no longer available.');
        show('retainOnce', {
          token: offer.token,
        });
      },
      retainOnce() {
        if (ui.modal !== 'retainOnce' || showError(retainWake(ui.form.token))) return;
        closeSheet();
        tip('Only tonight’s wake changed');
      },
    });
    function exportEvidenceRecord(f) {
      return recordFor(f.key);
    }
    sheetMap.exportEvidence = f => {
      const r = exportEvidenceRecord(f),
        e = evidenceSpan(r),
        cols = csvResult(r),
        known = r.endState !== 'unknown';
      return [
        'History CSV row',
        note(
          !known ? 'Off unconfirmed' : r.finished ? 'Finished' : 'Stopped early',
          esc(r.name) + ' · ' + date(r.start),
          known ? 'ok' : 'warn'
        ) +
          metric('Planned Off', dh(r.end)) +
          metric('Planned span', cols[12] + ' min') +
          metric('Observed end', known ? dh(r.actualEnd) : 'Blank') +
          metric('Programme minutes', known ? cols[2] + ' min' : 'Blank') +
          (r.observedStandby == null ? '' : metric('Standby seen', dh(r.observedStandby))) +
          (e?.interrupted ? metric('Between runs', duration(e.interrupted)) : '') +
          (e ? metric('Without a reading', duration(e.gaps)) : '') +
          info(
            known
              ? 'Programme minutes include scheduled 0% steps.'
              : 'The plan is kept in its own column. A later standby reading cannot tell us when the programme stopped.'
          ) +
          btn('saveHistoryRow', 'Save this row as CSV', 'solid full') +
          info('One sample record. Sleep data excluded.'),
      ];
    };
    handlers.exportEvidence = key =>
      show('exportEvidence', {
        key,
        showControl: false,
      });
    handlers.saveHistoryRow = () =>
      download('Nocturne-demo-record.csv', historyCsv([exportEvidenceRecord(ui.form)], false), 'text/csv');
    // === Heat limits and reminder controls ===
    function heatHeadroom(m, minutes) {
      const bounds = reportedRange(m),
        result = {};
      for (const key of ['t', 'f']) {
        const [lo, hi] = key === 'f' ? [5, 100] : bounds || [];
        if (!(lo < hi) || m[key] < lo || m[key] > hi) continue;
        const value = nearestControl(m, key, hi, minutes);
        if (value != null && value < hi)
          result[key] = {
            value,
            minutes,
            fraction: (value - lo) / (hi - lo),
          };
      }
      return result;
    }
    function reportedTrack(x, k, blocked, limit) {
      const limits = reportedRange(x);
      if (!limits || x.t < limits[0] || x.t > limits[1])
        return lockedTrack('Limits pending', temp(x.t), k, 'Last value');
      if (limits[0] === limits[1]) return lockedTrack('Fixed by this report', temp(limits[0]), k, 'Fixed');
      return range('manual.t', 'Temperature', x.t, ...limits, 0.5, 'temp', k, blocked, 0, '', limit);
    }
    function reminderControls() {
      if (!s.reminder) return '';
      const next = nextBedReminder();
      return (
        toggle(
          's.remindByProfile',
          'Use the profile bedtime',
          !!s.remindByProfile,
          'Follow the bedtime for the selected date.'
        ) +
        (s.remindByProfile
          ? select(
              's.remindLead',
              'Remind me',
              s.remindLead,
              Array.from(
                {
                  length: 25,
                },
                (_, i) => [i * 5, i ? duration(i * 5) + ' before' : 'At bedtime']
              )
            ) +
            (next
              ? metric('Next reminder', dh(next.due)) +
                info(esc(next.name) + ' · bedtime ' + dh(next.at)) +
                reminderShiftPreview(next)
              : '')
          : timeField('s.remindAt', 'Remind at', s.remindAt, 'Fixed time for this demo.')) +
        (!s.notifications
          ? info('Notifications are off.')
          : hasConfirmedNight()
            ? info('A confirmed night is running. The bedtime prompt stays quiet.')
            : '')
      );
    }
    for (const key of ['reminder', 'remindByProfile', 'remindLead', 'remindAt'])
      fields['s.' + key] = value => {
        s[key] = value;
        s.reminded = false;
      };
    function reminderCards() {
      const normal = s.reminded && s.notifications && s.reminder && s.now < s.reminded.until;
      const auto = activeAutoPrompt();
      return (
        (normal
          ? note('Bedtime reminder', esc(s.reminded.label) + ' ' + btn('dismissReminder', 'Dismiss', 'tiny'))
          : '') +
        (auto
          ? note(
              'Auto-start at ' + hm(auto.at),
              esc(auto.name) + ' · in ' + duration(auto.at - s.now) + ' ' + btn('dismissAutoPrompt', 'Dismiss', 'tiny')
            )
          : '')
      );
    }
    handlers.dismissAutoPrompt = () => {
      s.dismissedStart = s.startPrompt?.key;
      s.startPrompt = null;
    };
    // === Gestures, manual feedback and history sessions ===
    function releaseOK(key, identity) {
      if (releaseCurrent(key, identity)) return true;
      if (ui.modal) ui.sheetAlert = 'The controls changed while you were dragging. Nothing sent.';
      else journal('New reading · nothing sent', 'Check the current controls, then release again.', 'warn');
      return false;
    }
    function softerPanel(f) {
      const proposal = softerChoice(s.run, f.drop);
      if (!proposal || proposal.token !== f.key)
        return [
          'Review the current step',
          note('The offer has changed', 'Nothing sent. Return to Tonight and check the programme again.', 'warn') +
            btn('close', 'Back to Tonight', 'solid full'),
        ];
      const { from, step, back } = proposal;
      return [
        'Lower fan briefly',
        metric('Current fan', from + '%') +
          metric('Temporary fan', step.f + '%') +
          (softerChoice(s.run, 10)
            ? choose('softerDrop', f.drop, [
                [5, '−5 points'],
                [10, '−10 points'],
              ])
            : '') +
          metric('Temperature', temp(step.t) + ' · unchanged') +
          note(
            'At ' + hm(step.until),
            back.mode === 'pause'
              ? '0% fan · no airflow until ' + hm(back.until) + '.'
              : level(back) + ' · programme resumes.',
            'ok'
          ) +
          info(
            step.d < 10
              ? 'Only ' + duration(step.d) + ' fits before the next boundary. All later times stay the same.'
              : 'After ten minutes the original settings return. Wake and Off stay the same.'
          ) +
          btn('sendSofter', step.f + '% fan for ' + duration(step.d), 'solid full') +
          btn('close', 'Leave it as it is', 'outline full'),
      ];
    }
    sheetMap.softer = softerPanel;
    function openSofter(drop) {
      const offer = softerChoice(s.run, drop);
      if (!offer) return tip('Check the current Cool step.');
      show('softer', {
        drop,
        key: offer.token,
      });
    }
    handlers.softer = () => openSofter(softerChoice(s.run, 10) ? 10 : 5);
    fields.softerDrop = value => {
      if (softerChoice(s.run, ui.form.drop)?.token !== ui.form.key) return;
      openSofter(value);
    };
    handlers.sendSofter = () => {
      const err = applySofter({
        drop: ui.form.drop,
        token: ui.form.key,
      });
      if (err) return showError(err);
      closeSheet();
      tip('Temporary fan confirmed');
    };
    function quickComfort(r, f) {
      if (f.from !== 'Adjust programme' || f.kind !== 'temp' || !softerChoice(r, 5)) return '';
      return btn('softer', 'Lower fan briefly', 'outline full');
    }
    handlers.findFan = () => {
      const range = by('view').querySelector('[data-field="manual.f"]');
      if (!range || range.disabled) return;
      range.focus({
        preventScroll: true,
      });
      range.scrollIntoView({
        behavior: 'instant',
        block: 'center',
      });
    };
    function releaseReceipt() {
      if (!s.manual || !online() || !s.manual.verified || changingFan) return '';
      const confirmed = s.manual === ui.receiptOwner && s.manual.f === ui.fanConfirmed;
      return (
        '<div class="receipt stableReceipt" id="fanReceipt"><span class="speedReadout" aria-live="polite">' +
        (confirmed
          ? '<b class="receiptCheck">' + icon('check') + 'Confirmed ' + s.manual.f + '%</b>'
          : 'Running ' + s.manual.f + '%') +
        '</span></div>'
      );
    }
    function previewReceipt(value) {
      const x = by('fanReceipt')?.querySelector('.speedReadout');
      if (!x || !s.manual) return;
      if (dragSlider && !dragSlider.receipt) dragSlider.receipt = x.innerHTML;
      if (value === s.manual.f && dragSlider?.receipt) x.innerHTML = dragSlider.receipt;
      else
        x.textContent = 'Running ' + s.manual.f + '%' + (value === s.manual.f ? '' : ' · Release for ' + value + '%');
    }
    function noteManualSend(m, k, v) {
      noteReceipt(m, k, v);
      if (k !== 'f') return;
      ui.fanCount = (ui.fanCount || 0) + 1;
      ui.receiptOwner = m;
      ui.fanConfirmed = null;
      if (m.verified && online() && m.f === v && !changingFan) ui.fanConfirmed = v;
    }
    function dayButton(act, d, i, selected) {
      return btn(
        act + ':' + i,
        '<span>' + d.slice(0, 2) + '<span class="dayLetter">' + d[2] + '</span></span>',
        'daybtn ' + (selected ? 'picked' : ''),
        'aria-label="' + d + '" aria-pressed="' + selected + '"'
      );
    }
    function autoDays(a) {
      return (
        '<div class="week" role="group" aria-label="Automatic start days">' +
        days.map((d, i) => dayButton('autoDay', d, i, a.days.includes(i))).join('') +
        '</div>'
      );
    }
    function recordIdentity(x) {
      return JSON.stringify([x.key, x.start, x.actualEnd, x.type, x.name]);
    }
    sheetMap.sessionList = f => {
      const matches = f.rows.filter(x => f.sessionType === 'all' || x.type === f.sessionType);
      const visible = matches.slice(0, f.limit);
      return [
        'Choose a session',
        choose(
          'f.sessionType',
          f.sessionType,
          [
            ['all', 'All'],
            ['night', 'Nights'],
            ['nap', 'Naps'],
            ['preset', 'Presets'],
          ],
          'chips'
        ) +
          info(
            matches.length + ' ' + (matches.length === 1 ? 'session' : 'sessions') + ' · Last ' + ui.days + ' days'
          ) +
          (visible.length
            ? visible
                .map(x =>
                  jump(
                    'sessionOpen:' + x.index,
                    x.type === 'night' ? 'moon' : 'alarm',
                    esc(x.label),
                    esc(x.detail),
                    'sessionChoice'
                  )
                )
                .join('')
            : note('No sessions in this range', 'Try another type or choose a longer date range.')) +
          (matches.length > f.limit ? btn('sessionMore', 'Show more', 'soft full') : ''),
      ];
    };
    fields['f.sessionType'] = v => {
      ui.form.sessionType = v;
      ui.form.limit = 12;
      ui.scrollSheet = true;
    };
    handlers.sessionList = () => {
      const rows = historyList(ui.days).map((x, index) => ({
        index,
        key: x.key,
        type: x.type,
        identity: recordIdentity(x),
        label: date(x.start) + ' · ' + recordTimes(x),
        detail: x.name + ' · ' + recordMinutes(x),
      }));
      show('sessionList', {
        rows,
        limit: 12,
        sessionType: 'all',
      });
    };
    handlers.sessionMore = () => {
      ui.form.limit += 12;
    };
    handlers.sessionOpen = i => {
      const selected = ui.form.rows[+i];
      const position = historyList(ui.days).findIndex(x => recordIdentity(x) === selected?.identity);
      if (position < 0) return showError('The saved sessions changed. Choose the session again.');
      pickHistory(position);
      closeSheet();
      handlers.record(selected.key);
    };
    // === Tonight controls ===
    // One editing surface. Programme identity, live output and selected step are separate.
    function stepAt(p) {
      const cur = p === s.run && reporting() && !p.temp ? active(p) : null;
      const owner = id => JSON.stringify([s.device, p.profile?.id, p.type, id]);
      const tag = owner(p.id ?? null);
      if (ui.editTag !== tag) {
        // Only hand off a draft selection to its own newly started night.
        const sameStart =
          p === s.run &&
          p.type === 'night' &&
          p.stoppedAt == null &&
          ui.startedHere === p.id &&
          ui.editTag === owner(null);
        ui.startedHere = null;
        if (!sameStart) ui.stepKey = null;
        ui.editTag = tag;
        ui.editNote = null;
        ui.mini = null;
      }
      let x = ui.stepKey ? p.stages.find(st => st.key === ui.stepKey) : null;
      if (!x) {
        ui.stepKey = null;
        x = cur || p.stages.find(st => st.until > s.now) || p.stages[0];
      }
      ui.focus = ui.stepKey != null ? (x?.index ?? null) : null;
      return x;
    }
    const stepScope = p =>
      [
        s.device,
        s.session,
        p.id ?? 'draft',
        p.profile?.id,
        s.revision,
        p.wake,
        active()?.key,
        !!p.temp,
        p.untracked,
        quietNow(p),
      ].join('/');
    function chooseStep(raw) {
      const ended = recentNight();
      if (ended && ui.page === 'tonight' && ended.stages[+raw]) {
        markHistory();
        ui.pastStep = +raw;
        ui.revealStep = true;
        return;
      }
      const p = plan(),
        x = p.stages[+raw];
      if (!x) return;
      if (ui.modal) closeSheet();
      if (ui.page !== 'tonight') goTab('tonight');
      markHistory();
      stepAt(p);
      ui.stepKey = x.key;
      ui.focus = x.index;
      ui.mini = null;
      ui.editNote = null;
      ui.revealStep = true;
    }
    function closeStep() {
      ui.resetRequest = null;
      ui.stepKey = null;
      ui.focus = null;
      ui.editNote = null;
      ui.mini = null;
      ui.revealStep = false;
      if (recentNight()) ui.pastStep = null;
    }
    function stepBox(markup) {
      return (
        '<div class="inlineBox" id="stepEditor" data-stable="editor"' +
        (markup ? '' : ' hidden') +
        '>' +
        markup +
        '</div>'
      );
    }
    function tapStep(raw) {
      const index = Number(raw),
        zone = by('stepEditor');
      if (ui.page !== 'tonight' || ui.modal || dragSlider || !zone || !Number.isInteger(index)) return true;
      const past = recentNight();
      if (past) {
        if (!past.stages[index]) return true;
        if (ui.pastStep == null) markHistory();
        if (ui.pastStep === index) closeStep();
        else {
          ui.pastStep = index;
          ui.revealStep = 'bar';
        }
        return false;
      }
      const p = plan(),
        x = p.stages[index];
      if (!x) return true;
      stepAt(p);
      ui.resetRequest = null;
      const mini = !!ui.mini;
      if (!mini && ui.stepKey === x.key) closeStep();
      else {
        if (ui.stepKey == null && !mini) markHistory();
        ui.mini = null;
        ui.stepKey = x.key;
        ui.focus = index;
        ui.editNote = null;
        ui.revealStep = 'bar';
      }
      // A pure selection changes only the highlight and editor. Leave any swipe
      // position, schedule, stored drafts and notification state alone.
      if (mini) return false;
      const planBox = zone.closest('.livePlan');
      const open = ui.stepKey != null;
      const selected = planBox.querySelector('.nightStrip .bar.selected');
      const next = open ? planBox.querySelector('[data-part="bar' + index + '"]') : null;
      if (open && !next) return false;
      if (selected && selected !== next) {
        selected.classList.remove('selected');
        selected.setAttribute('aria-expanded', 'false');
      }
      if (next) {
        next.classList.add('selected');
        next.setAttribute('aria-expanded', 'true');
      }
      planBox
        .querySelectorAll('.durationTrace > span')
        .forEach((n, i) => n.classList.toggle('selected', open && i === index));
      if (open) {
        const fragment = document.createElement('template');
        fragment.innerHTML = stepDials(p, x);
        syncChildren(zone, fragment.content);
        zone.hidden = false;
        focusStep();
      } else {
        zone.hidden = true;
        zone.replaceChildren();
      }
      finishPaint();
      return true;
    }
    function adjustStep(change) {
      const p = plan(),
        x = stepAt(p);
      if (ui.page !== 'tonight' || !x || ui.stepKey !== x.key || ui.mini || ui.modal) return;
      const issue = setStage(x.key, change);
      const now = plan(),
        y = now.stages.find(v => v.key === x.key);
      if (!issue) ui.stepKey = x.key;
      const message =
        issue ||
        (change.reset
          ? 'Original settings restored'
          : y?.mode === 'pause'
            ? returnLine(now, y)
            : (s.run ? (active()?.key === x.key ? 'Applied' : 'Step ' + (x.index + 1) + ' saved') : 'Tonight only') +
              ' · ' +
              level(y));
      ui.editNote = {
        key: x.key,
        scope: stepScope(now),
        message,
        warn: !!issue,
      };
    }
    function returnLine(p, x) {
      const n = p.stages.slice(x.index + 1).find(y => y.mode !== 'pause');
      return n ? 'No airflow · Returns at ' + hm(n.at) : 'No further airflow · Off at ' + hm(p.end);
    }
    function smallOutput(x) {
      if (!x) return 'Standby';
      return x.mode === 'pause'
        ? 'No airflow · 0%'
        : niceMode(x) + ' · ' + (x.t != null ? temp(x.t) + ' · ' : '') + x.f + '%';
    }
    function nextLabel(p, x) {
      if (!x) return 'Check the programme timing';
      const actual = p.temp ? rehearsalPoint(p, s.now).x : x;
      const n = actual && nextOutput(p, actual);
      if (!n) return actual?.mode === 'pause' ? 'No more airflow tonight' : 'Standby at ' + hm(p.end);
      const prefix = actual.mode === 'pause' ? 'Airflow at ' : 'Next at ';
      return prefix + hm(n.at) + ' · ' + (n.mode === 'pause' ? '0% fan' : smallOutput(n));
    }
    function steadyHeader(p) {
      const live = !!s.run,
        r = s.run,
        n = p.type === 'night',
        x = live ? active(p) : p.stages[0],
        v = r?.temp || x,
        known = live && reporting() && !r.untracked;
      const title = p.name || 'Tonight',
        label = live
          ? p.type === 'preset'
            ? 'End preset'
            : p.type === 'nap'
              ? 'End nap'
              : r.untracked
                ? 'Off'
                : 'End night'
          : 'Start night';
      const wake = n ? 'Wake' : p.type === 'nap' ? (p.napKind === 'alarm' ? 'Alarm' : 'Nap wake') : 'Finish';
      const caption = '<span class="actionText">' + label + '</span>';
      const first = live
        ? btn('off', caption, 'nightStop', offIf(!online()))
        : btn('startNight', caption, 'nightStart', offIf(!!p.error || !online()));
      const state = !online()
        ? 'Offline'
        : p.untracked
          ? 'Untracked'
          : live && !known
            ? 'Checking'
            : p.temp
              ? 'Temporary'
              : live
                ? 'Running'
                : 'Ready';
      const line = !online()
        ? 'Output unknown'
        : live && !known
          ? 'Output unknown'
          : p.error
            ? 'Review timing'
            : smallOutput(v);
      const stepName = x && !p.temp ? 'Step ' + (x.index + 1) : '';
      const after = live && !known ? 'Check the BedJet report' : p.error ? 'Review the plan below' : nextLabel(p, x);
      const timing =
        wake + ' <b>' + hm(p.wake) + '</b>' + (p.type === 'preset' ? '' : ' · Off <b>' + hm(p.end) + '</b>');
      const normal =
        '<div class="outlet"><div class="airLine"><b class="' +
        (known ? 'onAir' : '') +
        '">' +
        state +
        (stepName ? ' · ' + stepName : '') +
        '</b><span>' +
        line +
        '</span></div><div class="coming">' +
        after +
        '</div></div>';
      const infoBox = '<div><h1>' + esc(title) + '</h1><div class="wakeOff">' + timing + '</div></div>';
      const head = '<div class="summaryTop">' + infoBox + first + '</div>';
      return '<section class="hero nightSummary" data-stable="overview" id="stopzone">' + head + normal + '</section>';
    }
    function stepHint(open) {
      return open ? 'Tap again to close' : 'Tap a step';
    }
    function stepGraph(p, x, archive = false, napAction = null) {
      const live = s.run === p && reporting() && !p.temp && !p.untracked ? active(p)?.index : -1;
      const rows = p.stages;
      const bar = (y, i) => {
        const mark = i === live,
          sel = y === x,
          label =
            'Step ' +
            (i + 1) +
            ' · ' +
            hm(y.at) +
            ' to ' +
            hm(y.until) +
            ' · ' +
            level(y) +
            (mark ? ' · Running' : archive ? ' · Recorded plan' : s.run && y.until <= s.now ? ' · Finished' : '');
        const cls = 'bar ' + y.mode + (sel ? ' selected' : '') + (mark ? ' live' : '');
        return btn(
          (napAction ? 'napPick:' : 'chartStep:') + i,
          '<span class="bar-time">' +
            hm(y.at) +
            '</span><span class="bay"><i style="--height:' +
            y.f +
            '%;--fill:' +
            y.f / 100 +
            '"></i><svg class="skipMark" aria-hidden="true" viewBox="0 0 20 20"><path d="M4 4.5v11L13 10Z" fill="currentColor"/><path d="M15 4.5v11" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>' +
            (mark ? '<em></em>' : '') +
            '</span><b class="eff">' +
            y.f +
            '%</b><span class="name">' +
            niceMode(y) +
            '</span>',
          cls,
          'aria-label="' +
            esc(label) +
            '" aria-controls="stepEditor" aria-expanded="' +
            sel +
            '" ' +
            (mark ? 'aria-current="step" ' : '') +
            'data-part="bar' +
            i +
            '" data-time-key="' +
            esc(y.key ?? String(i)) +
            '"'
        );
      };
      const count = rows.length;
      const scale = s.durationWidth
        ? '<div class="durationTrace" aria-hidden="true">' +
          rows
            .map(
              y =>
                '<span style="flex:' +
                y.d +
                ' 1 0" class="' +
                y.mode +
                (y === x ? ' selected' : '') +
                '"><i style="height:' +
                Math.max(6, y.f) +
                '%"></i></span>'
            )
            .join('') +
          '</div>'
        : '';
      const title = archive
        ? 'Last programme'
        : p.type === 'nap'
          ? 'Nap programme'
          : p.type === 'preset'
            ? 'Preset programme'
            : 'My programme';
      return (
        '<div class="stepZone" data-stable="graph"><div class="plotTitle"><h2>' +
        title +
        '</h2>' +
        (!archive && !napAction ? historyShortcut(p) : '') +
        (napAction ||
          (archive
            ? '<small class="stepHint">' + stepHint(!!x) + '</small>'
            : btn(
                'planDetails',
                'Details',
                'tiny planDetails',
                'aria-label="Programme details" aria-haspopup="dialog"'
              ))) +
        '</div>' +
        scale +
        '<div class="nightStrip" role="group" aria-label="Choose a programme step"><div class="bars" style="--count:' +
        count +
        '">' +
        rows.map(bar).join('') +
        '</div></div></div>'
      );
    }
    function stepHeading(x) {
      return '<b class="stageLabel">Step ' + (x.index + 1) + ' · ' + niceMode(x) + '</b>';
    }
    function staticMeter(label, value, tone) {
      return (
        '<div class="meter lockedMeter ' +
        tone +
        '"><span class="meterTitle"><span>' +
        label +
        '</span><output>' +
        value +
        '</output></span><span class="railBox"></span></div>'
      );
    }
    function stepDials(p, x) {
      const m = original(x),
        hold = editReason(p, x),
        why = !!hold,
        mute = x.mode === 'pause',
        preset = turboSetting(p, x);
      const enabled = !why && !p.error,
        fanMax = preset || stageFanMax(p, x),
        floor = preset || p.profile?.min || 5;
      const heat = m.mode === 'turbo',
        tone = mute ? 'pause' : m.mode;
      const [lo, hi] = temps[m.mode] || [0, 0],
        min = Math.max(lo, p.profile?.tmin ?? lo),
        max = Math.min(hi, p.profile?.tmax ?? hi);
      const offer = mute && enabled ? fanShortcut(p, x) : null,
        u = stageUndoFor(p, x.key);
      const resume = mute ? p.stages.slice(x.index + 1).find(y => y.mode !== 'pause') : null;
      const speed =
        m.mode === 'pause'
          ? staticMeter('Fan speed', '0%', tone)
          : range(
              'stage.f',
              preset ? 'Fan · 0% or ' + preset + '%' : 'Fan speed',
              x.f,
              0,
              fanMax,
              preset || 5,
              '%',
              tone,
              !enabled,
              floor
            );
      const target = offer?.value
        ? '<div class="meter lockedMeter pause"><span class="meterTitle"><span>No airflow</span><output>' +
          (resume ? 'Until <time>' + hm(resume.at) + '</time>' : 'Off <time>' + hm(p.end) + '</time>') +
          '</output></span>' +
          btn('restoreFan', 'Restore ' + offer.value + '% fan', 'soft restoreFan') +
          '</div>'
        : mute || heat || min >= max || !x.t
          ? staticMeter(heat ? 'Fixed temperature' : 'Temperature', mute ? 'Off' : temp(x.t), tone)
          : range('stage.t', 'Temperature', x.t, min, max, 0.5, 'temp', tone, !enabled);
      const note = ui.editNote,
        matching = note?.key === x.key && note.scope === stepScope(p);
      const hint = p.error
        ? 'Review the timing below.'
        : hold || (matching && note.warn ? note.message : mute && !offer ? returnLine(p, x) : '');
      const help = hold
        ? s.run && !s.run.untracked && reporting() && !s.run.temp && active()?.until - s.now === 1
          ? btn('boundary', 'Next step', 'tiny')
          : !online()
            ? btn('connect', 'Reconnect', 'tiny')
            : Math.abs(s.offset) > 90 || p.waitReport
              ? btn('freshRead', 'Read timer', 'tiny')
              : p.untracked
                ? btn('trackAgain', 'Track again', 'tiny')
                : ''
        : '';
      const undo =
        enabled && u
          ? btn('stageUndo', 'Undo', 'tiny undoStep', 'aria-label="Undo last change to step ' + (x.index + 1) + '"')
          : '';
      const label = niceMode(x),
        time = '<time>' + hm(x.at) + '</time>–<time>' + hm(x.until) + '</time>';
      return (
        '<div class="dialHeading editLine" aria-label="Step ' +
        (x.index + 1) +
        '"><b class="stageLabel">' +
        label +
        ' <span>' +
        time +
        '</span></b>' +
        undo +
        '</div><div class="dials stepDials" data-stable="rails">' +
        speed +
        target +
        '</div>' +
        (hint || help
          ? '<div class="editReceipt infoOnly"><span role="status" class="' +
            (matching && note.warn ? 'warn' : '') +
            '">' +
            esc(hint) +
            '</span>' +
            help +
            '</div>'
          : '')
      );
    }
    function programme(p) {
      const x = stepAt(p);
      if (!x)
        return card(
          'Programme',
          note('Check this plan', esc(p.error || 'No steps available.'), 'warn') +
            btn('setNight', 'Set tonight', 'soft full')
        );
      const mini = validMini(p),
        chosen = !mini && ui.stepKey != null ? x : null;
      return (
        '<section class="panel livePlan" data-stable="programme">' +
        stepGraph(p, chosen) +
        stepBox(mini ? miniEditor(p, mini) : chosen ? stepDials(p, chosen) : '') +
        '</section>' +
        nightActions(p) +
        (p.error
          ? note('Review this programme', esc(p.error), 'warn') +
            (p.missing?.length ? btn('missingEdits', 'Review missing edits', 'outline full') : '')
          : '')
      );
    }
    function programmeDetails(p) {
      const r = s.run,
        n = p.type === 'night',
        has = Object.keys(p.edits || {}).length;
      const napSource = {
        alarm: 'Phone alarm',
        end: 'End time',
        duration: 'Duration',
      };
      const meta = n
        ? r
          ? p.locked
            ? 'Wake locked'
            : p.source
          : s.profileId
            ? 'Tonight only'
            : s.weekly[dow(tod(s.now) < 720 ? s.now - 1440 : s.now)]
              ? 'Weekly schedule'
              : 'Default profile'
        : p.type === 'nap'
          ? napSource[p.napKind] || p.name
          : 'Saved preset';
      const list = p.stages
        .map((x, i) =>
          jump(
            'stage:' + i,
            x.mode === 'pause' ? 'moon' : x.mode,
            i + 1 + ' · ' + slotName(x) + ' · ' + hm(x.at),
            level(x) + ' · ' + duration(x.d)
          )
        )
        .join('');
      return (
        (n ? btn('rehearse', icon('ramp') + 'Rehearse tonight', 'soft full', offIf(!!p.error)) : '') +
        '<div class="planFacts">' +
        metric('Start', dh(p.start)) +
        (p.type !== 'preset' ? metric('Wake', dh(p.wake)) : '') +
        metric('Off', dh(p.end)) +
        metric('Duration', duration(p.end - p.start)) +
        metric('Edited steps', has + ' of ' + p.stages.length) +
        metric('Source', esc(meta || 'Programme')) +
        (r ? metric('Time left', duration(p.end - s.now)) : metric('Wake from', esc(p.source || 'Programme'))) +
        '</div><div id="stepResets">' +
        resetChoices(p) +
        '</div>' +
        (r
          ? btns(
              btn('advance:next', r.temp ? 'Next change' : 'Next step', 'soft'),
              btn(
                r.untracked ? 'trackAgain' : 'stopTracking',
                r.untracked ? 'Track again' : 'Stop tracking only',
                'outline'
              )
            )
          : '') +
        (!r
          ? btn('editor:' + p.profile.id, 'Edit saved profile', 'outline full')
          : p.type === 'nap'
            ? btn('napEdit', 'Edit saved nap', 'outline full') +
              info('For future naps only. Change this nap by tapping a step on Tonight.')
            : '') +
        (n && p.profile.mid.mode === 'turbo'
          ? note(
              turboTotal(p) + ' min of Turbo in Middle',
              p.profile.repeat ? 'Repeat is on.' : 'One shared allowance. Any remaining time runs as Heat.'
            )
          : '') +
        choose(
          's.durationWidth',
          s.durationWidth,
          [
            [false, 'Equal steps'],
            [true, 'By duration'],
          ],
          'seg mini'
        ) +
        '<div class="stepLinks">' +
        list +
        '</div>' +
        (!r ? preflightSheet(true)[1] : '') +
        btn('clock', 'Demo clock · ' + dh(s.now), 'ghost full')
      );
    }
    handlers.planDetails = () => {
      ui.resetRequest = null;
      show('planDetails');
    };
    sheetMap.planDetails = () => ['Programme details', programmeDetails(plan())];
    handlers.chartStep = tapStep;
    handlers.stage = chooseStep;
    handlers.chooseProfile = () => handlers.setNight();
    handlers.restoreFan = () => {
      const p = plan(),
        x = stepAt(p),
        a = x && fanShortcut(p, x);
      if (!a?.value || x.mode !== 'pause' || x.key !== ui.stepKey || ui.modal || ui.mini || p.error) return;
      adjustStep(a.change);
    };
    handlers.stageUndo = () => {
      const p = plan(),
        x = stepAt(p);
      if (!x || x.key !== ui.stepKey || ui.modal || ui.mini || p.error) return;
      const error = undoStage(x.key);
      ui.editNote = {
        key: x.key,
        scope: stepScope(plan()),
        message: error || 'Last step edit undone',
        warn: !!error,
      };
    };
    // Reset only eligible one-night edits. A real or simulated running clock never rewinds.
    function resettable(p) {
      return p.stages.filter(x => p.edits?.[x.key] && !editReason(p, x));
    }
    function resetChoices(p) {
      if (ui.mini || p.error) return '';
      const rows = resettable(p);
      if (!rows.length) return '';
      const selected = rows.find(x => x.key === ui.stepKey) ?? (rows.length === 1 ? rows[0] : null);
      const title = s.run ? 'Reset remaining steps' : 'Reset tonight';
      if (ui.resetRequest === undoIdentity(p)) {
        const affected = rows.length === 1 ? 'this step' : rows.length + ' steps';
        return (
          '<div class="resetNote">' +
          info(
            'Restore ' +
              affected +
              ' to the original fan speeds and temperatures, including skipped airflow. Wake time and saved settings stay unchanged.'
          ) +
          '<div class="twoCommands">' +
          btn('cancelReset', 'Cancel', 'outline') +
          btn('confirmReset', 'Reset steps', 'soft') +
          '</div></div>'
        );
      }
      return (
        '<div class="resetActions">' +
        (selected ? btn('resetStage:' + selected.index, 'Revert step ' + (selected.index + 1), 'outline') : '') +
        (p.type === 'night' ? btn('resetTonight', title, 'ghost') : '') +
        '</div>'
      );
    }
    handlers.resetStage = i => {
      const p = plan(),
        x = p.stages[+i];
      if (!x || p.error || ui.modal !== 'planDetails' || ui.mini || !resettable(p).includes(x)) return;
      const error = setStage(x.key, {
        reset: true,
      });
      if (error) return tip(error);
      ui.editNote = {
        key: x.key,
        scope: stepScope(plan()),
        message: 'Original settings restored',
      };
      closeSheet();
      tip('Step ' + (x.index + 1) + ' restored');
    };
    handlers.resetTonight = () => {
      const p = plan();
      if (ui.modal === 'planDetails' && !ui.mini && !p.error && p.type === 'night' && resettable(p).length)
        ui.resetRequest = undoIdentity(p);
    };
    handlers.cancelReset = () => {
      ui.resetRequest = null;
    };
    handlers.confirmReset = () => {
      const p = plan(),
        token = ui.resetRequest;
      ui.resetRequest = null;
      if (ui.modal !== 'planDetails' || ui.mini || p.error || p.type !== 'night' || token !== undoIdentity(p))
        return tip('Tonight has changed. Check the steps again.');
      const rows = resettable(p);
      if (!rows.length) return;
      const edits = copy(p.edits);
      for (const x of rows) delete edits[x.key];
      const next = limitNight(
        {
          ...p,
          edits,
          stages: stamp(
            p.start,
            p.stages.map(x => x.base),
            edits,
            p.profile
          ),
        },
        p.quietCap ?? null,
        p
      );
      if (next.error || next.stages.some(x => x.d > maxTime(x.mode, x.t, x.f)))
        return tip('The original settings no longer fit. Nothing changed.');
      if (s.run) {
        s.run.edits = edits;
        s.run.stages = next.stages;
        reviseRun();
      } else s.edits = edits;
      clearStageUndo();
      ui.editNote = null;
      const message = rows.length === 1 ? '1 step restored' : rows.length + ' steps restored';
      log(message);
      closeSheet();
      tip(message);
    };
    fields['stage.t'] = v =>
      adjustStep({
        t: v,
      });
    fields['stage.f'] = v =>
      adjustStep(
        v === 0
          ? {
              paused: true,
            }
          : {
              f: v,
              paused: false,
            }
      );
    function nightActions(p) {
      const r = s.run,
        n = p.type === 'night';
      const primary = !r
        ? btn('setNight', 'Set tonight', 'outline')
        : r.untracked
          ? btn('trackAgain', 'Track again', 'soft', offIf(!reporting()))
          : p.temp
            ? btn('endTemp', 'Resume now', 'soft', offIf(!reporting()))
            : n
              ? btn(
                  'briefPanel',
                  'Temporary change',
                  ui.mini?.type === 'brief' ? 'soft' : 'outline',
                  offIf(!reporting())
                )
              : btn('startNight', 'Start night instead', 'outline', offIf(!online() || p.test));
      const secondary = n
        ? btn(
            'alarmSheet',
            icon('alarm') +
              '<span>Alarm <time>' +
              (s.alarm == null ? 'off' : exactPhoneTime()) +
              '</time>' +
              (r?.locked ? ' · Locked' : '') +
              '</span>',
            'outline alarmQuick',
            'aria-label="Phone alarm · ' +
              (s.alarm == null ? 'Off' : exactPhoneTime()) +
              (r?.locked ? ' · Locked' : '') +
              '"'
          )
        : btn('advance:next', 'Next step', 'soft');
      return '<div class="nightActions slimActions" data-stable="nightTools">' + primary + secondary + '</div>';
    }
    function validMini(p) {
      const m = ui.mini;
      if (!m) return null;
      if (ui.page !== 'tonight' || !p || m.scope !== stepScope(p) || m.at !== s.now) {
        ui.mini = null;
        return null;
      }
      return m;
    }
    function openMini(type) {
      const p = plan();
      if (type !== 'brief') return;
      if (type === ui.mini?.type) {
        ui.mini = null;
        return;
      }
      if (
        ui.page !== 'tonight' ||
        p.type !== 'night' ||
        (type === 'brief' && (!s.run || !reporting() || p.temp || p.untracked))
      )
        return;
      markHistory();
      stepAt(p);
      ui.editNote = null;
      ui.resetRequest = null;
      ui.mini = {
        type,
        scope: stepScope(p),
        at: s.now,
        mode: 'cool',
        d: 5,
      };
      if (type === 'brief') {
        pickBrief('cool');
        alignDuration();
      }
      ui.revealStep = true;
    }
    function pickBrief(k) {
      const p = s.run,
        f = ui.mini;
      if (!p || !f || !['heat', 'cool'].includes(k)) return;
      const [lo, hi] = temps[k],
        floor = p.profile.min,
        ceiling = p.profile.max;
      f.mode = k;
      f.t = clamp(k === 'heat' ? 30 : 22, Math.max(lo, p.profile.tmin), Math.min(hi, p.profile.tmax));
      f.f = clamp(k === 'heat' ? 25 : 20, floor, ceiling);
    }
    function briefStep(m) {
      const p = s.run,
        x = {
          mode: m.mode,
          t: m.t,
          f: m.f,
          d: m.d,
          at: s.now,
          until: s.now + m.d,
        };
      const options = temporaryOptions(p, x, x.d);
      const issue =
        options.why ||
        (x.t < temps[x.mode][0] || x.t > temps[x.mode][1] || x.t < p.profile.tmin || x.t > p.profile.tmax
          ? 'Outside the profile temperature range.'
          : temporaryIssue(p, m.d));
      return {
        x,
        issue,
        clash: firstSilentConflict(p, s.now, x.until),
        dest: options.next,
      };
    }
    function miniEditor(p, m) {
      const close = btn('closeMini', 'Cancel', 'ghost');
      const options = p.profile;
      const { x, issue, clash, dest } = briefStep(m);
      const [lo, hi] = temps[x.mode],
        low = Math.max(lo, options.tmin),
        high = Math.min(hi, options.tmax),
        max = options.max;
      const allowed = temporaryOptions(p, x, m.d),
        maxMinutes = allowed.high;
      const durations = maxMinutes
        ? Array.from(
            {
              length: maxMinutes - allowed.low + 1,
            },
            (_, i) => [allowed.low + i, duration(allowed.low + i)]
          )
        : [[m.d, '—']];
      const when =
        issue ||
        (clash
          ? 'Overlaps ' + duration(clash.length) + ' at 0%. Review first.'
          : 'Resume ' + (dest ? niceMode(dest) + ' ' + dest.f + '%' : 'programme') + ' at ' + hm(x.until));
      return (
        '<div class="dialHeading briefPicks"><b>Temporary</b>' +
        select('briefMode', 'Mode', m.mode, [
          ['cool', 'Cool'],
          ['heat', 'Heat'],
        ]) +
        select('mini.d', 'For', m.d, durations) +
        '</div><div class="dials">' +
        range('mini.f', 'Fan speed', m.f, options.min, max, 5, '%', m.mode) +
        (low >= high
          ? staticMeter('Temperature', low > high ? 'Unavailable' : temp(low), m.mode)
          : range('mini.t', 'Temperature', x.t, low, high, 0.5, 'temp', x.mode)) +
        '</div><div class="twoCommands stepFoot briefFinish">' +
        (issue
          ? '<span class="warn" role="status">' + esc(when) + '</span>'
          : btn(
              'runBrief',
              (clash ? 'Review overlap' : names[x.mode] + ' for ' + duration(x.d)) + info(esc(when)),
              'soft'
            )) +
        close +
        '</div>'
      );
    }
    Object.assign(handlers, {
      briefPanel() {
        openMini('brief');
      },
      closeMini() {
        ui.mini = null;
      },
      runBrief() {
        const p = plan(),
          m = validMini(p);
        if (!m || m.type !== 'brief') return tip('Review the night again.');
        const { x, issue } = briefStep(m);
        if (showError(issue)) return;
        if (tryTemporary(p, [x])) {
          ui.mini = null;
          by('toast').textContent = '';
        }
      },
    });
    function alignDuration() {
      const f = ui.mini;
      if (f?.type !== 'brief' || !s.run) return;
      const options = temporaryOptions(s.run, f, f.d);
      if (options.high) f.d = options.d;
    }
    fields.briefMode = k => {
      pickBrief(k);
      alignDuration();
    };
    for (const k of ['d', 't', 'f'])
      fields['mini.' + k] = v => {
        if (validMini(plan())) {
          ui.mini[k] = v;
          alignDuration();
        }
      };
    function focusStep() {
      if (!ui.revealStep) return;
      const direct = ui.revealStep === 'bar';
      ui.revealStep = false;
      const strip = by('view').querySelector('.nightStrip');
      if (!strip) return;
      const b = strip.querySelector('[aria-expanded=true]');
      if (b) {
        const box = strip.getBoundingClientRect(),
          v = b.getBoundingClientRect();
        if (v.left < box.left - 1) strip.scrollLeft += v.left - box.left;
        else if (v.right > box.right + 1) strip.scrollLeft += v.right - box.right;
      }
      if (direct) return;
      const editor = by('view').querySelector('.livePlan'),
        view = by('view'),
        v = editor.getBoundingClientRect(),
        bounds = view.getBoundingClientRect();
      // Keep the page anchored on a tap. Bring the editor back only from a link below it.
      if (v.bottom <= bounds.top + 64 || v.top > bounds.bottom - 44) view.scrollTop += v.top - bounds.top - 5;
    }
    function nightUtilities(p) {
      return s.manual
        ? btn(
            'alarmSheet',
            icon('alarm') + 'Phone alarm · ' + (s.alarm == null ? 'Off' : exactPhoneTime()),
            'outline full'
          )
        : '';
    }
    // Reuse the live DOM. Never replace a selected control to change its value or caption.
    function syncNode(dst, src) {
      if (dst.nodeType === 3) {
        if (dst.nodeValue !== src.nodeValue) dst.nodeValue = src.nodeValue;
        return;
      }
      if (!dst.attributes) return;
      if (dst.isEqualNode(src) && !dst.matches('input,select,textarea') && !dst.querySelector('input,select,textarea'))
        return;
      for (const a of Array.from(dst.attributes))
        if (!(dst.tagName === 'DETAILS' && a.name === 'open') && !src.hasAttribute(a.name)) dst.removeAttribute(a.name);
      for (const a of src.attributes) if (dst.getAttribute(a.name) !== a.value) dst.setAttribute(a.name, a.value);
      if (dst.tagName === 'INPUT') {
        if (dst.type === 'checkbox') {
          if (dst.checked !== src.checked) dst.checked = src.checked;
        } else if (
          dst.type !== 'file' &&
          dst.value !== src.value &&
          !((dst.type === 'text' || dst.type === 'search') && document.activeElement === dst)
        )
          dst.value = src.value;
        return;
      }
      if (dst.tagName === 'TEXTAREA' && document.activeElement === dst) return;
      syncChildren(dst, src);
      if (dst.tagName === 'SELECT' && dst.value !== src.value) dst.value = src.value;
    }
    const keepPart = node =>
      node?.getAttribute?.('data-stable') ||
      node?.getAttribute?.('data-part') ||
      node?.getAttribute?.('data-field') ||
      node?.id ||
      '';
    function syncChildren(dst, src) {
      const items = Array.from(src.childNodes);
      for (let j = 0; j < items.length; j++) {
        const next = items[j],
          id = keepPart(next);
        let old = dst.childNodes[j];
        if (!old) {
          dst.append(next.cloneNode(true));
          continue;
        }
        if (id && id !== keepPart(old)) {
          const existing = Array.from(dst.children).find(n => keepPart(n) === id && n.nodeName === next.nodeName);
          if (existing && existing !== old) {
            dst.insertBefore(existing, old);
            old = existing;
          }
        }
        if (old.nodeName !== next.nodeName || old.nodeType !== next.nodeType || keepPart(old) !== id)
          if (keepPart(old) && items.slice(j + 1).some(n => keepPart(n) === keepPart(old)))
            dst.insertBefore(next.cloneNode(true), old);
          else dst.replaceChild(next.cloneNode(true), old);
        else syncNode(old, next);
      }
      while (dst.childNodes.length > items.length) dst.lastChild.remove();
    }
    function panelHTML(host, markup, part) {
      if (host.dataset.scene !== part) {
        host.innerHTML = markup;
        host.dataset.scene = part;
        return;
      }
      const target = document.createElement('template');
      target.innerHTML = markup;
      syncChildren(host, target.content);
    }
    function refreshHeader() {
      const h = by('header'),
        bar = header();
      if (h.dataset.headerPage !== ui.page || !by('pin')) {
        h.innerHTML = bar + '<div id="pin" hidden></div>';
        h.dataset.headerPage = ui.page;
        return;
      }
      const data = document.createElement('template');
      data.innerHTML = bar;
      const held = h.firstElementChild.hidden;
      syncNode(h.firstElementChild, data.content.firstElementChild);
      h.firstElementChild.hidden = held;
    }
    // === Quick modes, settings and reminders ===
    const sourceNames = {
      extendCool: 'Extend Cool',
      extendWarm: 'Extend Warm',
      default: 'Built-in default',
    };
    const quickSourceLabel = m =>
      s.linkedQuick?.includes(m) ? 'Linked · ' + sourceNames[useExtension(m).source] : 'Saved separately';
    function quickLink(f) {
      if (f.key === 'turbo') return '';
      const { value, source } = useExtension(f.key);
      return (
        choose(
          'f.follow',
          f.follow,
          [
            [false, 'Separate'],
            [true, 'Follow Extend'],
          ],
          'seg'
        ) +
        (f.follow
          ? note(
              sourceNames[source] + ' · ' + duration(value.d),
              level(value) +
                '. Applies to Quick and the widget. If neither Extend slot matches, the built-in default applies.'
            ) +
            info(
              'If both customised actions use ' +
                names[f.key] +
                ', Extend Warm has priority. Choose Separate to keep the current values independent.'
            )
          : '')
      );
    }
    function quickImpact(f) {
      const next = {
          ...s.wakePresets,
          [f.key]: f.x,
        },
        lines = [];
      for (const m of s.linkedQuick || []) {
        const now = useExtension(m),
          future = useExtension(m, next);
        if (now.source !== future.source || ['t', 'f', 'd'].some(k => now.value[k] !== future.value[k]))
          lines.push(
            'Quick ' +
              names[m] +
              ' and widget → ' +
              sourceNames[future.source] +
              ' · ' +
              level(future.value) +
              ' · ' +
              duration(future.value.d)
          );
      }
      return lines.join(' · ') || 'No Quick button changes. See Saved presets to choose which ones follow Extend.';
    }
    function openingSummary(at, p, nap = s.nap) {
      const now = napPlan(nap),
        next = p.stages[0];
      if (!next) return '';
      const body = metric('At ' + hm(at), level(next) + ' · ' + duration(next.d));
      if (now.profile?.id === p.profile?.id && now.wake - now.start === p.wake - at) return body;
      return (
        body +
        note(
          'Opening changes before the start',
          'Now · ' +
            esc(now.profile?.name || 'None') +
            ' · ' +
            (now.stages[0] ? level(now.stages[0]) : 'Unavailable') +
            '. Scheduling confirms ' +
            esc(p.profile?.name || 'the new opening') +
            ' until ' +
            hm(p.end) +
            '. A further change blocks delivery.',
          'warn'
        )
      );
    }
    function removalSummary(f) {
      const p = findProfile(f.id);
      if (!p) return ['Profile unavailable', info('Review your list of profiles.')];
      const reason = profileBlock(p.id),
        linked = s.auto.profile === p.id,
        n = linked && s.auto.enabled ? autoPlan() : null;
      const tonight = s.profileId === p.id,
        linkedIfRemoved = linked || tonight;
      return [
        'Remove ' + esc(p.name) + '?',
        info(esc(impact(p))) +
          (linked
            ? note(
                'Auto-start will stay off',
                (n?.at ? 'Next start · ' + dh(n.at) + '. ' : '') +
                  'Restoring this profile will not re-enable the schedule. Select a profile and enable Auto-start again.',
                'warn'
              )
            : '') +
          (tonight
            ? note(
                'Tonight will return to the weekly plan',
                'Tonight’s changes for this profile will be cleared. Saved profiles are unaffected.',
                'warn'
              )
            : '') +
          (reason
            ? info(esc(reason))
            : btn('removeYes', linkedIfRemoved ? 'Remove and clear links' : 'Remove profile', 'danger full')) +
          btn('close', 'Keep profile', 'ghost full'),
      ];
    }
    function alarmProposal(f) {
      const t = f.enabled ? f.time : null,
        seconds = f.enabled ? f.seconds || 0 : 0,
        shift = seconds && f.align ? 1 : 0;
      const change = reviewAlarm(t, f.source, shift);
      const block =
        shift && !alignmentAllowed(t, f.source, change)
          ? 'The next minute does not fit the current wake rule or programme. Keep the current timing or review the night.'
          : '';
      return {
        t,
        seconds,
        shift,
        change,
        block,
      };
    }
    function secondControls(f, q) {
      const { seconds, t, shift, block, change } = q,
        raw = alarmMinutes(t, seconds);
      const boundary = change.after?.wake,
        delta = boundary != null ? 60 * (boundary - nextAt(change.after.start, t)) - seconds : null;
      const description =
        delta == null || change.held
          ? 'The phone time is separate from the current programme.'
          : (delta < 0 ? -delta + ' seconds before' : delta + ' seconds after') +
            ' the phone alarm. Off ' +
            hm(change.after.end) +
            '.';
      return (
        '<details class="subMinute" data-stable="instant"><summary>Exact phone time · ' +
        raw.phone +
        '</summary><div class="stack">' +
        select(
          'f.seconds',
          'Seconds',
          seconds,
          Array.from(
            {
              length: 60,
            },
            (_, i) => [i, pad(i) + ' s']
          )
        ) +
        (seconds
          ? choose(
              'f.align',
              !!shift,
              [
                [false, hm(raw.ordinary) + ' · usual'],
                [true, hm(raw.aligned) + ' · later'],
              ],
              'seg'
            ) +
            note(
              shift ? 'At or after the alarm · this night only' : 'Whole-minute timing',
              block || description,
              block ? 'warn' : ''
            )
          : '') +
        info('No phone setting changes. The sample programme uses whole minutes.') +
        '</div></details>'
      );
    }
    fields['f.seconds'] = n => {
      ui.form.seconds = clamp(n, 0, 59);
      ui.form.align = false;
    };
    function exactPhoneTime() {
      return s.alarmSeconds ? hm(s.alarm) + ':' + pad(s.alarmSeconds) : hm(s.alarm);
    }
    for (const key of ['time', 'source', 'enabled'])
      fields['f.' + key] = value => {
        if (ui.modal === 'alarm' && ui.form[key] !== value) {
          ui.form.align = false;
          if (key === 'time') ui.form.seconds = 0;
        }
        ui.form[key] = value;
      };
    // The morning summary reuses the same area. Recorded and planned values stay distinct.
    function recentNight() {
      const r = s.records?.[0];
      if (
        !r ||
        s.run ||
        s.manual ||
        s.resume ||
        !r.finished ||
        r.type !== 'night' ||
        s.now < r.actualEnd ||
        s.now >= Math.min(r.actualEnd + 360, (day(r.actualEnd - 720) + 1) * 1440 + 720) ||
        ui.hideFinished === r.key ||
        s.profileId ||
        s.wakeOverride != null ||
        s.quietPlan ||
        Object.keys(s.edits || {}).length ||
        !r.stages.length
      )
        return null;
      return r;
    }
    function morningView(r) {
      const done = r.endState === 'confirmed',
        title = esc(r.name);
      const stages = r.stages.map((a, i) => ({
          ...a,
          index: i,
          until: a.at + a.d,
        })),
        p = {
          ...r,
          stages,
        };
      const id = ui.pastKey === r.key ? ui.pastStep : ui.focus;
      ui.pastKey = r.key;
      ui.pastStep = id != null && stages[id] ? id : null;
      const x = ui.pastStep != null ? stages[ui.pastStep] : null;
      const status = !done ? 'Off unconfirmed' : !online() ? 'Last report' : 'Standby';
      const measured = () => {
        const recorded = r.playback?.filter(a => a.at < x.until && a.at + a.d > x.at) || [];
        const complete = sum(recorded, a => Math.min(x.until, a.at + a.d) - Math.max(x.at, a.at)) === x.d;
        const uniform = complete && recorded.every(a => !differentOutput(x, a));
        const detail = uniform
          ? 'Recorded · ' + duration(x.d)
          : complete
            ? 'Planned · Actual output varied'
            : 'Planned · Incomplete readings';
        return detail;
      };
      const actions =
        btn('page:recap', 'Weekly recap', 'outline') +
        btn('clock', 'Demo clock', 'outline') +
        btn('alarmSheet', 'Phone alarm', 'outline');
      return (
        '<section class="hero nightSummary" data-stable="overview" id="stopzone"><div class="summaryTop"><div><h1>' +
        title +
        '</h1><div class="wakeOff">Wake <b>' +
        hm(r.wake) +
        '</b> · Off <b>' +
        hm(r.end) +
        '</b></div></div>' +
        btn('nextNight', 'New plan', 'nightStart') +
        '</div><div class="outlet"><div class="airLine"><b class="' +
        (done ? 'onAir' : '') +
        '">Night ended</b><span>' +
        status +
        '</span></div><div class="coming">' +
        (done ? 'Off confirmed at ' + hm(r.actualEnd) : 'Check the latest BedJet report') +
        '</div></div></section><section class="panel livePlan" data-stable="programme">' +
        stepGraph(p, x, true) +
        stepBox(
          x
            ? '<div class="dialHeading">' +
                stepHeading(x) +
                '<span>' +
                hm(x.at) +
                '–' +
                hm(x.until) +
                '</span></div><div class="dials" data-stable="rails">' +
                pastMeter('Fan speed', x.f + '%', x.f, x.mode) +
                pastMeter(
                  'Temperature',
                  x.t != null ? temp(x.t) : 'Off',
                  x.t != null ? (100 * (x.t - 19)) / 24 : 0,
                  x.mode
                ) +
                '</div><div class="editReceipt" role="status">' +
                measured() +
                ' · Step ' +
                (x.index + 1) +
                ' of ' +
                stages.length +
                '</div>'
            : ''
        ) +
        '<div class="twoCommands">' +
        btn('record:' + r.key, 'View this night', 'soft') +
        btn('checkin:' + r.key, 'Sleep notes', 'outline') +
        '</div></section><div class="nightActions" data-stable="nightTools">' +
        actions +
        '</div>'
      );
    }
    function pastMeter(title, value, pct, tone) {
      return (
        '<div class="meter lockedMeter ' +
        tone +
        '" style="--pct:' +
        clamp(pct, 0, 100) +
        '%"><span class="meterTitle"><span>' +
        title +
        '</span><output>' +
        value +
        '</output></span><span class="railBox"><i></i></span></div>'
      );
    }
    handlers.nextNight = () => {
      ui.hideFinished = s.records[0]?.key;
      ui.editTag = null;
      ui.stepKey = null;
      ui.focus = null;
      ui.mini = null;
    };
    function wakeTimingCard(rows, period = 7) {
      const data = rows.map(r => ({
        ...r,
        intervals: sleepPieces(r).map(x => ({
          kind: x.kind === 0 ? 'awake' : 'asleep',
          from: x.at * 60,
          until: (x.at + x.d) * 60,
        })),
      }));
      const { eligible, repeat } = weeklyWakeTiming(data);
      const title = repeat ? 'Waking within ten minutes' : 'Wake timing';
      const lead = repeat
        ? level(repeat.next) + ' · ' + repeat.dates.size + ' distinct dates'
        : eligible >= 2
          ? 'No repeated timing in these readings.'
          : 'Too few dates with both sleep stages and confirmed airflow changes.';
      const why = repeat
        ? 'The timing alone cannot explain what woke you.'
        : 'A planned step alone cannot confirm an airflow change.';
      return card(
        title,
        info(lead) +
          info(why) +
          summary(
            'How the comparison works',
            metric('Eligible dates', eligible + ' of ' + period) +
              info(
                'Each date counts once. A wake must start within ten minutes of a confirmed change, with sleep before and after. Totals-only nights still count towards average sleep.'
              )
          )
      );
    }
    function shortDuration(n) {
      return n < 60 ? n + ' min' : Math.floor(n / 60) + 'h' + (n % 60 ? ' ' + (n % 60) + 'm' : '');
    }
    function lockedTrack(title, value, tone, hint) {
      return (
        '<div class="meter lockedMeter fixedReading ' +
        tone +
        '"><span class="meterTitle"><span>' +
        title +
        '</span><output>' +
        value +
        '</output></span><span class="fixedReason">' +
        hint +
        '</span></div>'
      );
    }
    function delayPreview(starts) {
      const rows = starts.map(r => ({
        id: r.key,
        at: r.at * 60,
        blocked: !!(r.reason || r.occupiedUntil),
      }));
      const index = clamp(
        ui.form.when ??
          Math.max(
            0,
            rows.findIndex(r => !r.blocked)
          ),
        0,
        rows.length - 1
      );
      const focus = rows[index],
        delay = ui.form.lateBy ?? 10;
      const current = eligibleBooking(rows, focus.at + delay, ui.form.booked ? focus : null);
      const verdict = current.keep
        ? 'Keep this booking'
        : current.due
          ? 'Start still eligible'
          : current.choice
            ? 'Use next eligible start'
            : 'No eligible start shown';
      return summary(
        'Check a delayed start',
        select(
          'f.when',
          'Start to check',
          index,
          starts.map((x, i) => [i, dh(x.at)])
        ) +
          select('f.lateBy', 'Delay', delay, [
            [10, '10 seconds'],
            [300, '5 minutes'],
            [899, '14 min 59 s'],
            [900, '15 minutes'],
          ]) +
          toggle('f.booked', 'Already booked', !!ui.form.booked) +
          metric(verdict, current.choice ? dh(current.choice.at / 60) : '—') +
          info(
            'Preview only. Skipped starts are ignored, and a valid existing booking takes priority. Delivery still depends on the phone and the BedJet.'
          )
      );
    }
    function reminderShiftPreview(next) {
      const season = ui.shiftSeason || 'march',
        bed = ui.shiftTime ?? tod(next.at),
        lead = s.remindLead || 0;
      const r = clockReminder(season, bed, lead);
      return summary(
        'UK clock-change preview',
        choose('ui.shiftSeason', season, [
          ['march', 'March'],
          ['october', 'October'],
        ]) +
          timeField('ui.shiftTime', 'Test bedtime', bed) +
          info(r.config.date + ' · ' + duration(lead) + ' before bed · Preview only') +
          metric('Bedtime used', r.bedtime.stamp) +
          metric('Reminder', r.due.stamp) +
          info(
            r.shifted
              ? 'This time falls in the missing hour, so bedtime moves forward one hour.'
              : r.overlap
                ? 'The first occurrence is used. There is one reminder.'
                : 'The scheduled and delivered times use the same clock.'
          ) +
          btn('pick:ui.shiftTime:90', 'Try 01:30', 'outline full')
      );
    }
    function memoryChoice(m) {
      ui.rememberTag = liveKey();
      return (
        '<select aria-label="Keep future edits for this BedJet" data-field="saveEdits" class="rememberChoice" ' +
        offIf(!!changingFan) +
        '><option value="save" ' +
        (!m.once ? 'selected' : '') +
        '>Save edits</option><option value="once" ' +
        (m.once ? 'selected' : '') +
        '>This run only</option></select>'
      );
    }
    fields.saveEdits = v => {
      if (!s.manual?.verified || !online() || ui.rememberTag !== liveKey() || queue || changingFan || dragSlider)
        return;
      s.manual.once = v === 'once';
    };
    // === Mobile ===
    // Screen wake belongs to this visible Bedside session. No background or saved opt-in.
    const bedsideWake = {
      generation: 0,
      state: 'off',
      lock: null,
      battery: null,
      timer: null,
      reason: '',
    };
    const canWakeScreen = () => window.isSecureContext && typeof navigator.wakeLock?.request === 'function';
    function wakeMarkup() {
      const w = bedsideWake,
        available = canWakeScreen(),
        active = w.state === 'on',
        busy = w.state === 'pending';
      const detail = !available
        ? 'Screen wake is unavailable in this browser.'
        : busy
          ? 'Checking screen access…'
          : w.reason ||
            (active
              ? w.battery
                ? 'Stops at 20% battery when unplugged.'
                : 'Battery unavailable. Stops after 15 minutes.'
              : typeof navigator.getBattery === 'function'
                ? 'Stops at 20% battery when unplugged.'
                : 'Battery unavailable. Limited to 15 minutes.');
      return (
        btn(
          'wakeDisplay',
          '<span>Keep screen awake</span><b>' + (busy ? '…' : active ? 'On' : 'Off') + '</b>',
          'outline wakeToggle full',
          'role="switch" aria-label="Keep screen awake" aria-checked="' +
            active +
            '" aria-describedby="wakeReason" ' +
            offIf(!available)
        ) +
        '<small id="wakeReason" role="status">' +
        esc(detail) +
        '</small>'
      );
    }
    function updateWakeUI() {
      const w = by('bedsideWake');
      if (!w || ui?.page !== 'bedside') return;
      refreshBedside();
      const t = document.createElement('template');
      t.innerHTML = wakeMarkup();
      syncChildren(w, t.content);
    }
    function leaveWake(reason = '', redraw = true) {
      const w = bedsideWake;
      w.generation++;
      if (w.timer != null) clearTimeout(w.timer);
      w.timer = null;
      if (w.battery)
        for (const name of ['levelchange', 'chargingchange']) w.battery.removeEventListener(name, checkWakeBattery);
      const lock = w.lock;
      w.lock = null;
      w.battery = null;
      w.reason = reason;
      w.state = 'off';
      if (lock && !lock.released) Promise.resolve(lock.release()).catch(() => {});
      if (redraw) updateWakeUI();
    }
    function checkWakeBattery() {
      const b = bedsideWake.battery;
      if (b && !b.charging && b.level <= 0.2) leaveWake('Off at 20% battery or less. Plug in to use it.');
    }
    async function startWake() {
      const w = bedsideWake;
      if (ui.page !== 'bedside' || document.hidden || !canWakeScreen()) return;
      if (w.state !== 'off') return leaveWake();
      const generation = ++w.generation;
      const current = () => w.generation === generation && ui.page === 'bedside' && !document.hidden;
      w.state = 'pending';
      w.reason = '';
      updateWakeUI();
      try {
        let battery = null;
        if (typeof navigator.getBattery === 'function') {
          let guard;
          try {
            battery = await Promise.race([
              navigator.getBattery(),
              new Promise(ok => {
                guard = setTimeout(() => ok(null), 1500);
              }),
            ]);
          } catch {
          } finally {
            clearTimeout(guard);
          }
        }
        if (!current()) return;
        if (battery && Number.isFinite(battery.level) && typeof battery.charging === 'boolean') {
          w.battery = battery;
          for (const name of ['levelchange', 'chargingchange']) battery.addEventListener(name, checkWakeBattery);
          checkWakeBattery();
          if (!current()) return;
        }
        const lock = await navigator.wakeLock.request('screen');
        if (!current()) {
          if (!lock.released) await lock.release();
          return;
        }
        if (lock.released) return leaveWake('Screen wake was declined. Check power saving.');
        w.lock = lock;
        w.state = 'on';
        lock.addEventListener(
          'release',
          () => {
            if (w.lock === lock) leaveWake('Screen wake ended. Tap to turn it on again.');
          },
          {
            once: true,
          }
        );
        if (!w.battery)
          w.timer = setTimeout(() => {
            if (current()) leaveWake('The 15-minute limit was reached.');
          }, 9e5);
        updateWakeUI();
      } catch {
        if (current()) leaveWake('Screen wake unavailable. Check power saving or browser permissions.');
      }
    }
    handlers.wakeDisplay = () => {
      startWake();
    };
    function exitBedside() {
      if (bedsideWake.state !== 'off' || bedsideWake.reason) leaveWake('', false);
    }
    document.addEventListener('visibilitychange', () => {
      if (document.hidden && bedsideWake.state !== 'off') leaveWake('Off while you were away. Tap to restart.');
    });
    window.addEventListener('pagehide', () => {
      if (bedsideWake.state !== 'off') leaveWake('Screen wake ended.');
    });
    function bedside() {
      const x = actual(),
        live = reporting() && (!s.manual || s.manual.verified),
        m = s.manual,
        p = s.run,
        until = p ? nextOutputTime() : m?.end;
      const next = p && until != null && until < p.end ? rehearsalPoint(p, until)?.x : null;
      const status = !online() ? 'Disconnected' : !live ? 'Check the timer' : x ? level(x) : 'Standby';
      return (
        '<section class="bedsidePanel" id="stopzone"><div class="between bedsideHead"><span>' +
        esc(device().name) +
        '</span>' +
        btn('back', 'Full view', 'outline') +
        '</div><div class="bedsideReading"><div class="bedsideTime">' +
        hm(s.now) +
        '</div><h1>' +
        status +
        '</h1>' +
        (live && until
          ? info(
              (next ? 'At ' + hm(until) + ' · ' + level(next) : 'Off at ' + hm(until)) +
                ' · in ' +
                duration(until - s.now)
            )
          : '') +
        '</div><div class="bedsideActions">' +
        (live && m ? range('manual.f', 'Fan speed', m.f, 5, 100, 5, '%', 'bedsideMeter', !!changingFan) : '') +
        '<div id="bedsideWake">' +
        wakeMarkup() +
        '</div>' +
        (online()
          ? btn('off', 'Turn BedJet off', 'dangerfill full', offIf(!!queue))
          : btn('connect', 'Reconnect', 'outline full')) +
        '</div></section>'
      );
    }
    // Show one full night per wake date on Tonight. Never substitute usage for missing sleep.
    function recapPreview() {
      const rows = recapReadings(historyList(3), day(s.now), false, 3).included;
      const nightBars = Array.from(
        {
          length: 3,
        },
        (_, i) => {
          const d = day(s.now) - 2 + i,
            x = rows.find(r => day(r.actualEnd) === d);
          const val = s.health ? x?.asleep : x?.elapsed;
          return '<span>' + shortDay(d * 1440) + ' <b>' + (val > 0 ? shortDuration(val) : '—') + '</b></span>';
        }
      ).join('');
      return btn(
        'page:recap',
        '<span class="recapTitle"><b>Weekly recap</b><small>' +
          (s.health ? 'Asleep' : 'Programme') +
          '</small></span><span class="threeDays">' +
          nightBars +
          '</span>' +
          icon('chevron_next'),
        'item scenic recapMini'
      );
    }
    function weeklyRecap() {
      const period = [7, 14, 30].includes(ui.recapDays) ? ui.recapDays : 7;
      const result = recapReadings(historyList(period), day(s.now), ui.allSessions, period),
        entries = result.entries;
      const asleep = result.included.filter(x => x.asleep && s.health);
      const known = new Set(result.included),
        latest = ui.recapExpanded ? entries : entries.slice(0, 3);
      const recents = latest
        .map(x => {
          const included = known.has(x),
            missing = x.endState === 'unknown',
            type = x.type === 'nap' ? 'Nap' : x.type === 'preset' ? 'Preset' : x.finished ? 'Night' : 'Stopped';
          return btn(
            'record:' + x.key,
            '<span>' +
              date(x.actualEnd) +
              '<small>' +
              esc(x.name) +
              ' · ' +
              (missing ? 'Off unknown' : !included ? 'Excluded' : type) +
              '</small></span><span>' +
              shortDuration(x.elapsed) +
              (s.health ? info(x.asleep ? shortDuration(x.asleep) + ' asleep' : 'No sleep data') : '') +
              '</span>' +
              icon('chevron_next'),
            'recapRecord'
          );
        })
        .join('');
      const reviews = s.reviews.filter(x => !x.key || entries.some(r => r.key === x.key));
      return (
        top(period === 7 ? 'Weekly recap' : 'Sleep recap') +
        choose(
          'ui.recapDays',
          period,
          [
            [7, '7 days'],
            [14, '14 days'],
            [30, '30 days'],
          ],
          'seg recapRange'
        ) +
        '<section class="panel recapOverview">' +
        choose('ui.allSessions', !!ui.allSessions, [
          [false, 'Full nights'],
          [true, 'All sessions'],
        ]) +
        stats(
          ['Avg programme', result.average == null ? '—' : duration(result.average)],
          ['Avg sleep', asleep.length ? duration(avg(asleep, x => x.asleep)) : '—']
        ) +
        info(
          result.included.length +
            ' of ' +
            entries.length +
            ' sessions included' +
            (s.health ? ' · ' + asleep.length + ' with sleep' : '')
        ) +
        (result.missing ? note('Off unconfirmed', result.missing + ' excluded from both averages.', 'warn') : '') +
        (recents || info('No sessions in this period.')) +
        (entries.length > 3
          ? btn(
              'expandRecap',
              ui.recapExpanded ? 'Show latest three' : 'Show all ' + entries.length + ' sessions',
              'tiny full',
              'aria-expanded="' + !!ui.recapExpanded + '"'
            )
          : '') +
        summary(
          'How the averages work',
          info(
            (ui.allSessions
              ? 'Includes naps, presets and stopped programmes with a known finish.'
              : 'One completed night per wake date. Programme time includes 0% steps.') +
              ' A dash means no data. Dates are based on when the session ended.'
          )
        ) +
        '</section>' +
        jump('page:history', 'moon', 'Night history', 'Explore stages, playback and exports') +
        (s.health ? wakeTimingCard(entries, period) : '') +
        card(
          'Morning feedback',
          reviews.length
            ? reviews.map(r => metric(esc(r.name), esc(r.feel))).join('')
            : info('No check-ins in this period.'),
          btn('checkin', 'Check in', 'tiny')
        )
      );
    }
    fields['ui.recapDays'] = v => {
      if ([7, 14, 30].includes(+v)) {
        ui.recapDays = +v;
        ui.recapExpanded = false;
        ui.scrollPage = 0;
      }
    };
    handlers.expandRecap = () => {
      ui.recapExpanded = !ui.recapExpanded;
      if (!ui.recapExpanded) ui.scrollPage = 0;
    };
    // A scheduled nap can be customised without replacing the Quick nap preset.
    function openNapDraft(scheduled = false, carry = null) {
      const source = scheduled ? scheduledSettings() : s.nap;
      ui.nap = copy(carry || source);
      ui.nap.steps ??= napOpening();
      ui.napContext = scheduled ? 'ticket' : 'nap';
      ui.napIndex = null;
      ui.napStored = JSON.stringify(source);
      ui.napBaseline = JSON.stringify(s.nap);
      ui.napUndo = null;
      ui.napOriginalTime = scheduled ? (s.ticket?.at ?? nextAt(s.now, ui.ticketTime ?? 900)) : null;
      ui.napAt = ui.napOriginalTime;
      ui.napOpening = false;
    }
    function ticketStart() {
      return ui.page === 'ticket' && ui.napContext === 'ticket' && Number.isFinite(ui.napAt)
        ? ui.napAt
        : nextAt(s.now, ui.ticketTime ?? (s.ticket ? tod(s.ticket.at) : 900));
    }
    const napStart = () => (ui.page === 'ticket' ? ticketStart() : s.now);
    const napDraftPlan = () => napPlan(ui.nap, napStart());
    const hasNapChanges = () =>
      ['ticket', 'nap'].includes(ui.page) &&
      ui.napContext === ui.page &&
      (JSON.stringify(ui.nap) !== ui.napStored || ui.napOriginalTime !== ui.napAt);
    fields['ui.ticketTime'] = v => {
      ui.ticketTime = v;
      ui.napAt = nextAt(s.now, v);
      syncNapDraft();
    };
    function syncNapDraft(clear = false) {
      if (!ui.nap) return;
      if (clear) {
        ui.napUndo = null;
        ui.napIndex = null;
      }
      if (!napDraftPlan().canTail) ui.nap.tail = false;
      if (!napDraftPlan().stages[ui.napIndex]) ui.napIndex = null;
    }
    function napStateAt(n, p, x) {
      if (x.phase === 'after') return 'tail';
      if (n.opening !== 'custom') return 'linked';
      return x.index < n.steps.length ? 'opening' : 'fill';
    }
    function napPick(i) {
      const p = napDraftPlan(),
        x = p.stages[+i];
      if (!x) return;
      ui.napIndex = ui.napIndex === x.index ? null : x.index;
      if (ui.napIndex != null) ui.focusNapBar = true;
    }
    function focusNapBar() {
      if (!ui.focusNapBar) return;
      ui.focusNapBar = false;
      const strip = by('view').querySelector('.nightStrip'),
        b = strip?.querySelector('[aria-expanded=true]');
      if (!b) return;
      const outer = strip.getBoundingClientRect(),
        inner = b.getBoundingClientRect();
      if (inner.left < outer.left) strip.scrollLeft += inner.left - outer.left;
      else if (inner.right > outer.right) strip.scrollLeft += inner.right - outer.right;
    }
    function adjustNapDraft(key, val) {
      const n = ui.nap,
        p = napDraftPlan(),
        x = p.stages[ui.napIndex];
      if (!x || ui.modal || !['nap', 'ticket'].includes(ui.page)) return;
      const part = napStateAt(n, p, x);
      if (part === 'linked') return;
      const old = {
        nap: copy(n),
        index: x.index,
      };
      if (part === 'tail') n[key === 't' ? 'tailTemp' : 'tailFan'] = val;
      else if (part === 'fill') n[key === 't' ? 'fillT' : 'fan'] = val;
      else {
        const i = x.index,
          slot = n.steps[i];
        if (key === 'f' && val === 0 && slot.mode !== 'pause')
          n.steps[i] = {
            ...ph('pause', null, 0, slot.d),
            skipFrom: ph(slot.mode, slot.t, slot.f, slot.d),
          };
        else if (key === 'f' && val > 0 && skippedNapSource(slot))
          n.steps[i] = {
            ...skippedNapSource(slot),
            f: val,
          };
        else if (slot.mode !== 'pause') slot[key] = val;
      }
      if (JSON.stringify(n) !== JSON.stringify(old.nap))
        ui.napUndo = {
          ...old,
          after: JSON.stringify(n),
        };
    }
    fields['napDraft.f'] = v => adjustNapDraft('f', v);
    fields['napDraft.t'] = v => adjustNapDraft('t', v);
    handlers.napPick = napPick;
    handlers.restoreNapDraft = () => {
      const source = skippedNapSource(ui.nap?.steps?.[ui.napIndex]);
      if (source) adjustNapDraft('f', source.f);
    };
    handlers.undoNapDraft = () => {
      const old = ui.napUndo;
      if (old && old.after === JSON.stringify(ui.nap)) {
        ui.nap = old.nap;
        ui.napIndex = old.index;
      }
      ui.napUndo = null;
    };
    function napDials(p, x) {
      const n = ui.nap,
        part = napStateAt(n, p, x),
        i = x.index,
        source = part === 'opening' ? skippedNapSource(n.steps[i]) : null;
      const mode = source?.mode || x.mode,
        turbo = mode === 'turbo',
        mute = x.mode === 'pause';
      const undo =
        ui.napUndo?.index === i && ui.napUndo.after === JSON.stringify(n)
          ? btn('undoNapDraft', 'Undo', 'tiny undoStep')
          : '';
      const head =
        '<div class="dialHeading editLine"><b class="stageLabel">' +
        niceMode(x) +
        ' <span>' +
        hm(x.at) +
        '–' +
        hm(x.until) +
        '</span></b>' +
        undo +
        '</div>';
      if (part === 'linked')
        return (
          head +
          metric('From ' + esc(p.profile?.name || 'profile'), level(x)) +
          btn('customiseNapOpening', 'Copy opening to customise', 'outline full') +
          info('Leaves the original profile unchanged.')
        );
      const fan =
        mode === 'pause'
          ? staticMeter('Fan speed', '0%', 'pause')
          : range(
              'napDraft.f',
              turbo ? 'Fan · 0% or 100%' : 'Fan speed',
              x.f,
              part === 'opening' ? 0 : 5,
              100,
              turbo ? 100 : 5,
              '%',
              mode,
              false,
              5
            );
      const target = source
        ? '<div class="meter lockedMeter pause"><span class="meterTitle"><span>No airflow</span><output>Until ' +
          hm(x.until) +
          '</output></span>' +
          btn('restoreNapDraft', 'Restore ' + source.f + '% fan', 'soft restoreFan') +
          '</div>'
        : mute || turbo
          ? staticMeter(turbo ? 'Fixed temperature' : 'Temperature', mute ? 'Off' : temp(x.t), x.mode)
          : range('napDraft.t', 'Temperature', x.t, ...temps[x.mode], 0.5, 'temp', x.mode);
      const other =
        part === 'opening'
          ? btn('phase:napSteps:' + i, 'Edit mode and duration · ' + shortDuration(n.steps[i].d), 'tiny full')
          : part === 'fill'
            ? select(
                'napMode',
                'Until wake',
                n.fillMode,
                modeOpts(false).filter(([k]) => k !== 'turbo')
              )
            : selectTime('ui.nap.extra', 'After wake', n.extra, [5, 10, 15, 20, 30]);
      return head + '<div class="dials stepDials">' + fan + target + '</div>' + other;
    }
    handlers.customiseNapOpening = () => {
      const p = napDraftPlan(),
        list = p.profile?.start;
      if (!list?.length || ui.nap.opening === 'custom') return;
      ui.nap.opening = 'custom';
      ui.nap.steps = list.map(x =>
        x.mode === 'turbo' ? ph('turbo', 43, 100, Math.min(10, x.d)) : ph(x.mode, x.t, x.f, x.d)
      );
      ui.nap.fill = false;
      ui.nap.tail = false;
      ui.napUndo = null;
      if (list.some(x => x.mode === 'turbo' && (x.f !== 100 || x.d > 10)))
        tip('Custom nap Turbo uses 100% for up to 10 min. Check the plan.');
    };
    function napTiming(n, p) {
      const when =
        n.kind === 'duration'
          ? '<div class="napDuration">' +
            durationInput('ui.nap.cap', n.cap, 600) +
            '<b>' +
            duration(n.cap) +
            '</b></div>' +
            summary(
              'Duration slider and presets',
              range('ui.nap.cap', 'Duration', n.cap, 1, 600, 1, 'min') +
                choose(
                  'ui.nap.cap',
                  n.cap,
                  [5, 15, 30, 60, 90, 120].map(v => [v, v + 'm']),
                  'chips'
                )
            )
          : n.kind === 'end'
            ? timeField('ui.nap.end', 'End time', n.end)
            : metric('Next alarm', nextNapAlarm() != null ? dh(nextNapAlarm()) : 'None');
      return (
        choose('ui.nap.kind', n.kind, [
          ['duration', 'Duration'],
          ['end', 'End time'],
          ['alarm', 'Alarm'],
        ]) + when
      );
    }
    function napStructure(n, p) {
      const custom = n.opening === 'custom';
      const opening = select('ui.nap.opening', 'Opening', n.opening, [
        ['custom', 'Custom'],
        ['@start', 'Profile at start'],
        ...profOpts(),
      ]);
      if (!custom)
        return (
          opening +
          info(
            n.opening === '@start'
              ? 'Uses the evening profile for the selected start. The next evening begins at noon.'
              : 'Only the opening runs, up to your chosen time.'
          ) +
          (n.opening === '@start' ? openingSummary(p.start, p, n) : '') +
          btn('customiseNapOpening', 'Copy opening to customise', 'outline full')
        );
      return (
        opening +
        phaseRows('napSteps', n.steps) +
        btn('phase:napSteps:new', 'Add opening step', 'outline full') +
        toggle('ui.nap.fill', 'Fill to wake', n.fill, 'Run one mode for the time left after the opening.') +
        (n.fill
          ? select(
              'napMode',
              'Until wake',
              n.fillMode,
              modeOpts(false).filter(([k]) => k !== 'turbo')
            ) +
            range('ui.nap.fillT', 'Temperature', n.fillT, ...temps[n.fillMode], 0.5, 'temp', n.fillMode) +
            range('ui.nap.fan', 'Fan speed', n.fan, 5, 100, 5, '%', n.fillMode)
          : '') +
        (p.canTail
          ? toggle('ui.nap.tail', 'Keep Cool running', n.tail, 'Optional airflow after wake.') +
            (n.tail
              ? selectTime('ui.nap.extra', 'Extra time', n.extra, [5, 10, 15, 20, 30]) +
                range('ui.nap.tailFan', 'Fan speed', n.tailFan, 5, 100, 5, '%', 'cool') +
                range('ui.nap.tailTemp', 'Temperature', n.tailTemp, 19, 31, 0.5, 'temp', 'cool')
              : '')
          : info('Fill to wake to add airflow afterwards.'))
      );
    }
    function napSurface(scheduled) {
      const context = scheduled ? 'ticket' : 'nap';
      if (ui.napContext !== context) openNapDraft(scheduled, scheduled ? null : ui.nap);
      const n = ui.nap,
        p = napDraftPlan(),
        t = s.ticket,
        at = p.start,
        expired = scheduled && at <= s.now;
      const edited = JSON.stringify(n) !== ui.napStored;
      const problem = expired ? 'Start time passed. Choose a new start.' : p.error;
      const title = scheduled ? 'Scheduled nap' : 'Quick nap';
      const action = scheduled ? 'scheduleNap' : 'saveNap';
      const label = scheduled ? (t ? 'Reschedule' : 'Schedule nap') : 'Save nap';
      const x = p.stages[ui.napIndex];
      const start = scheduled ? timeField('ui.ticketTime', 'Start · ' + shortDay(at), tod(at)) : '';
      const planned = problem
        ? note('Check the nap', esc(problem), 'warn') + napAdvice(n)
        : '<div class="napTimes">' +
          stats(['Start', dh(at)], ['Wake', dh(p.wake)], ['Off', dh(p.end)]) +
          '</div>' +
          (p.wanted > p.wake - at
            ? info(
                'Opening ends ' +
                  duration(p.wanted - (p.wake - at)) +
                  ' early. Choose Fill to wake for the full duration.'
              )
            : '');
      const ticket =
        scheduled && t
          ? '<div class="savedNapStatus">' +
            (needsReview()
              ? note(ticketIssue(), 'Check the changes and reschedule before delivery.', 'warn')
              : metric('Saved start', dh(t.at) + ' · Off ' + hm(t.off))) +
            (hasNapChanges() ? info('Changes apply when you reschedule.') : '') +
            '</div>'
          : '';
      const notice = scheduled && !t && s.ticketNote ? note('Last outcome', esc(s.ticketNote)) : '';
      const trigger = btn(action, label, 'solid full', offIf(!!problem));
      const options = btn(
        'napStructure',
        ui.napOpening ? 'Done' : 'Edit steps',
        'tiny planDetails',
        'aria-controls="napSteps" aria-expanded="' + !!ui.napOpening + '"'
      );
      return (
        top(title) +
        ticket +
        notice +
        '<section class="panel napSettings">' +
        start +
        napTiming(n, p) +
        '</section><section class="panel livePlan napTimeline" data-stable="napDraft">' +
        stepGraph(p, x, false, options) +
        stepBox(x && !ui.napOpening ? napDials(p, x) : '') +
        '<div id="napSteps" class="napExtras"' +
        (ui.napOpening ? '' : ' hidden') +
        '>' +
        (ui.napOpening ? napStructure(n, p) : '') +
        '</div>' +
        planned +
        '</section>' +
        (scheduled ? ticketChanges() + clashNotice(at, p) : '') +
        (scheduled && (edited || t?.custom)
          ? info('For this nap only. Your Quick nap preset stays the same.')
          : !scheduled && t && edited
            ? note(
                'A nap is scheduled',
                'Saving changes to this preset means you’ll need to review and reschedule it.',
                'warn'
              )
            : '') +
        trigger +
        (scheduled
          ? t
            ? btn('cancelTicket', 'Cancel scheduled nap', 'outline full')
            : ''
          : btn('saveNap:schedule', 'Choose a start time', 'outline full')) +
        (scheduled && t
          ? summary(
              'Simulate delivery',
              select('s.sim.delivery', 'Job arrives', s.sim.delivery, [
                ['on', 'On time'],
                ['busy', 'BedJet busy'],
                ['late', '1 minute late'],
              ]) +
                btn('deliverNap', 'Advance to delivery', 'outline full', offIf(hasNapChanges())) +
                info(
                  hasNapChanges()
                    ? 'Save or discard the draft before testing the scheduled nap.'
                    : 'A skipped start is recorded once and cannot run later.'
                )
            )
          : '') +
        (scheduled && s.run?.type === 'nap' ? btn('tab:tonight', 'View running nap', 'soft full') : '') +
        (scheduled ? deliveryLog() : '')
      );
    }
    function napEditor() {
      return napSurface(false);
    }
    function ticketView() {
      return napSurface(true);
    }
    handlers.napStructure = () => {
      ui.napOpening = !ui.napOpening;
      ui.napIndex = null;
    };
    function startEditingNap() {
      if (ui.page === 'ticket') {
        ui.napOpening = true;
        return;
      }
      openNapDraft(false);
      changePage('nap');
    }
    function saveNapDraft(mode) {
      const p = napDraftPlan();
      if (mode === 'schedule') {
        const draft = copy(ui.nap);
        ui.ticketTime = s.ticket ? tod(s.ticket.at) : 900;
        ui.napContext = null;
        backPage();
        openNapDraft(true, draft);
        changePage('ticket');
        return;
      }
      if (showError(p.error)) return;
      s.nap = copy(ui.nap);
      if (!p.canTail) s.nap.tail = false;
      ui.napContext = null;
      backPage();
      if (needsReview()) tip('Nap saved · reschedule to confirm the changes');
      else savedSetting('Nap settings saved');
    }
    function saveTicketDraft(at, skip = null) {
      const editing = ui.page === 'ticket' && ui.napContext === 'ticket';
      if (editing) {
        if (at !== ticketStart() || at <= s.now) return 'Select a new start time.';
        if (ui.napBaseline !== JSON.stringify(s.nap)) return 'The preset changed. Reopen the scheduled nap.';
      }
      const error = scheduleNap(at, skip, editing ? ui.nap : s.nap);
      if (error) return error;
      if (editing) {
        ui.napOriginalTime = ui.napAt;
        ui.napStored = JSON.stringify(ui.nap);
        ui.napUndo = null;
        ui.napIndex = null;
        ui.napOpening = false;
        ui.scrollPage = 0;
      }
      return '';
    }
    function discardNapDialog(next, tab) {
      if (!hasNapChanges()) return false;
      show('napDiscard', {
        next,
        tab,
      });
      return true;
    }
    sheetMap.napDiscard = () => [
      'Discard nap changes?',
      info('The saved preset and scheduled nap will stay unchanged.') +
        btn('close', 'Keep editing', 'solid full') +
        btn('discardNap', 'Discard changes', 'outline full'),
    ];
    handlers.discardNap = () => {
      const { next, tab } = ui.form;
      ui.napContext = null;
      closeSheet();
      if (next === '@back') backPage();
      else changePage(next, tab);
    };
    function napRow(p, nap) {
      const r = s.run;
      if (r?.type === 'nap') return '';
      return (
        '<div class="quickrow napRow">' +
        btn('startNap', 'Start nap', 'outline', offIf(!online() || !!nap.error)) +
        '<div class="grow">' +
        (nap.error
          ? info('Review timing')
          : info(
              shortDuration(nap.wake - s.now) +
                (nap.end > nap.wake ? ' + ' + shortDuration(nap.end - nap.wake) + ' Cool' : '') +
                '<br>' +
                (nap.end === nap.wake ? 'Off ' : 'Wake ') +
                hm(nap.wake) +
                (nap.end === nap.wake ? '' : ' · Off ' + hm(nap.end))
            )) +
        '</div>' +
        btn('napEdit', 'Edit', 'tiny', 'aria-label="Edit quick nap"') +
        (!s.ticket ? btn('page:ticket', 'Schedule', 'tiny', 'aria-label="Schedule a nap"') : '') +
        '</div>'
      );
    }
    // === Lake ===
    // Adapted from Nocturne's LakeIllustration.kt. See the project licence and notices.
    // Draw in the same 390 × 490 coordinates, with a finite, local animation loop.
    function lakeArtist(canvas, kind) {
      const c = canvas.getContext('2d', {
        alpha: false,
      });
      if (!c || typeof Path2D === 'undefined') return null;
      const { sin, cos, abs, PI, min, max, exp } = Math,
        tau = 2 * PI,
        rad = PI / 180;
      const ease = s => {
        const p = min(1, max(0, s));
        return p * p * (3 - 2 * p);
      };
      const noise = Float32Array.from(
        {
          length: 1200,
        },
        (_, i) => {
          const r = sin(i * 16.873 + 31.12) * 18457.19;
          return r - Math.floor(r);
        }
      );
      const pal = [
          ['#080e27', '#363e7a', '#ef9fa4', '#6e6593', '#222c57', '#101933', '#080e22', '#ffdfb4'],
          ['#151034', '#643a64', '#ffb174', '#a75a6c', '#542e56', '#2c1d3b', '#100e20', '#ffaf65'],
          ['#061329', '#184d6a', '#a7e6de', '#477d91', '#1b435e', '#12263e', '#060e25', '#bffffa'],
          ['#09091e', '#472442', '#ffa349', '#9e5052', '#593044', '#2b1c36', '#0c0c21', '#ffd179'],
        ][kind],
        glow = pal[7];
      const gradient = (y, end, ...colors) => {
        const g = c.createLinearGradient(0, y, 0, end);
        colors.forEach((v, i) => g.addColorStop(i / (colors.length - 1), v));
        return g;
      };
      const sky = gradient(0, 310, ...pal.slice(0, 3)),
        water = gradient(310, 490, ...pal.slice(3, 7)),
        shadow = gradient(385, 490, '#070c1800', '#070b19');
      const inside = (x, y, sx, sy, run) => {
        c.save();
        c.translate(x, y);
        c.scale(sx, sy);
        run();
        c.restore();
      };
      const alpha = a => {
        c.globalAlpha = min(1, max(0, a));
      };
      const path = (p, ink, a = 1, w = 0) => {
        if (a <= 0) return;
        alpha(a);
        if (w) {
          c.strokeStyle = ink;
          c.lineWidth = w;
          c.stroke(p);
        } else {
          c.fillStyle = ink;
          c.fill(p);
        }
      };
      const fill = (x, y, w, h, ink, a = 1) => {
        alpha(a);
        c.fillStyle = ink;
        c.fillRect(x, y, w, h);
      };
      const line = (x, y, u, v, ink, a, w) => {
        if (a <= 0) return;
        alpha(a);
        c.strokeStyle = ink;
        c.lineWidth = w;
        c.beginPath();
        c.moveTo(x, y);
        c.lineTo(u, v);
        c.stroke();
      };
      const oval = (x, y, rx, ry, ink, a = 1, w = 0) => {
        if (a <= 0 || rx <= 0 || ry <= 0) return;
        alpha(a);
        c.beginPath();
        c.ellipse(x, y, rx, ry, 0, 0, tau);
        if (w) {
          c.strokeStyle = ink;
          c.lineWidth = w;
          c.stroke();
        } else {
          c.fillStyle = ink;
          c.fill();
        }
      };
      const dot = (x, y, r, ink, a = 1, w = 0) => oval(x, y, r, r, ink, a, w);
      const star = new Path2D('M0 -1.4L.18 -.22L1 0L.18 .2L0 1.4L-.18 .2L-1 0L-.18 -.22Z');
      const crescent = new Path2D();
      crescent.arc(0, 0, 1, 10 * rad, 265 * rad);
      crescent.bezierCurveTo(-0.51, -0.02, 0.33, 0.57, 0.984, 0.179);
      crescent.closePath();
      const lights = new Map();
      function halo(x, y, r, ink, a) {
        if (a <= 0 || r <= 0) return;
        if (!lights.has(ink)) {
          const g = c.createRadialGradient(0, 0, 0, 0, 0, 1);
          g.addColorStop(0, ink);
          g.addColorStop(1, ink + '00');
          lights.set(ink, g);
        }
        inside(x, y, r, r, () => dot(0, 0, 1, lights.get(ink), a));
      }
      function spark(x, y, r, ink, a = 1) {
        if (a <= 0 || r <= 0) return;
        halo(x, y, r * 3, ink, 0.27 * a);
        inside(x, y, r, r, () => path(star, ink, a));
      }
      const ridges = Array.from(
        {
          length: 4,
        },
        (_, j) => {
          const p = new Path2D();
          p.moveTo(0, 312);
          for (let i = 0; i <= 151; i++) {
            const u = i / 150,
              d = abs(u - 0.51),
              x = u * 390;
            const y = min(
              311,
              310 *
                (1 -
                  (0.16 -
                    0.048 * j +
                    d * (0.31 - 0.025 * j) +
                    0.05 * sin(j * 4 + u * 12) +
                    0.036 * cos(i * 0.14 + 1.6 * j) +
                    0.015 * sin(i * 0.47) +
                    noise[i + j] * 0.012)) +
                (j > 1 ? 24.8 * (1 - d * 2) : 0)
            );
            if (j > 1) {
              const h = (4 + noise[i + 45] * 25) * max(0, d - 0.08) * (j === 3 ? 1.9 : 1);
              p.lineTo(x - 1.25, y + 2);
              p.lineTo(x, y - h);
            }
            p.lineTo(x + 1.25, y);
          }
          p.lineTo(390, 312);
          p.closePath();
          return p;
        }
      );
      const shores = [0, 1].map(side => {
        const p = new Path2D('M0 357L47 387L121 434L137 490L0 490Z');
        for (let i = 0; i < 25; i++) {
          const u = i / 25,
            x = u * 133,
            y = 377 + 78 * u,
            h = 490 * (1 - u) * (0.08 + noise[i + side * 53] * 0.38);
          p.rect(x - 0.9, y - h, 1.8, h);
          for (let j = 0; j < 22; j++) {
            const v = j / 22,
              w = (0.08 + v) * h * 0.18 * (0.6 + noise[i * 22 + j] * 0.5),
              top = y - h * (1 - v);
            p.moveTo(x, top - h * 0.08);
            p.lineTo(x + w, top + w * 0.6);
            p.lineTo(x, top + w * 0.25);
            p.lineTo(x - w, top + w * 0.68);
            p.closePath();
          }
        }
        return p;
      });
      function reflect(x, width, colour, t, intensity) {
        if (intensity <= 0) return;
        for (let i = 0; i < (width < 30 ? 22 : 85); i++) {
          const f = noise[i + 78],
            y = 310 + 180 * f,
            cx = x + (noise[i] - 0.5) * width * (0.2 + f) + 4 * sin(i + t * 2);
          oval(
            cx,
            y,
            1 + width * (0.06 + 0.16 * noise[i + 1]),
            0.5,
            colour,
            (0.14 + 0.48 * noise[i + 123]) * (1 - f) * intensity
          );
        }
      }
      function wish(t) {
        const u = ease(t / 1.8),
          a = 1 - ease((t - 1.7) / 0.4);
        if (a > 0) {
          for (let i = 0; i < 45; i++) {
            const p = max(0, u - i * 0.006);
            dot(31 + 168 * p, 40 + 276 * p * p, 1.6 - i * 0.029, '#ffecc2', a * (0.7 - i * 0.015));
          }
          spark(31 + 168 * u, 40 + 276 * u * u, 5, '#fff1c8', a);
        }
        halo(199, 310, 90, glow, 0.5 * exp(4 * -abs(t - 1.8)));
        for (let i = 0; i < 4; i++) {
          const p = min(1, max(0, (t - 1.6 - i * 0.45) / 4.2));
          oval(199, 328 + p * 78, 218 * p, 48 * p, glow, 0.85 * (1 - p), 1.5 - p);
        }
      }
      const paper = gradient(-1, 0.8, '#ff924f', '#ffd689', '#ffffca');
      const lamp = new Path2D('M-.55 .74C-.87 -.29 -.95 -.7 -.74 -1Q0 -1.33 .74 -1C.95 -.7 .87 -.29 .55 .74Z');
      function lantern(x, y, r, t, a) {
        halo(x, y, r * 4, '#ff914a', 0.34 * a);
        halo(x, y, r * 2, '#ffb653', 0.53 * a);
        inside(x, y, r, r, () => {
          c.rotate(5.73 * rad * sin(t + x));
          path(lamp, paper, a);
          fill(-0.32, -1.1, 0.64, 1.82, '#fffbb6', 0.36 * a);
          oval(0, 0.75, 0.57, 0.14, '#ed7b36', a);
          oval(0, 0.72, 0.4, 0.08, '#fff8c4', a);
          line(0, 0.9, 0, 1.25, '#ffcb82', a, 0.04);
        });
      }
      function fleet(t) {
        for (let i = 0; i < 15; i++) {
          const u = (t - 2.5 * noise[i + 9]) / 8;
          if (u < 0) continue;
          const x = 31 + 328 * noise[i + 6] + 10 * sin(4 * u + i),
            y = 310 * (1.1 - u * (0.56 + noise[i] * 0.78)),
            r = 3 + 9 * (i / 15) ** 3;
          lantern(x, y, r, t, ease(u * 6));
          reflect(x, r * 2, '#ffad58', t, 0.44 * ease(u * 6));
        }
        const x = 191 + 13 * sin(t * 0.87),
          y = 322 - 183 * ease(t / 6) + sin(t * 2) * 3;
        lantern(x, y, 19, t, 1);
        reflect(x, 55, '#ffc16c', t, 0.86);
        for (let i = 0; i < 60; i++) {
          const f = (noise[i] + t * 0.18) % 1;
          dot(x + sin(i + f * 2) * f * 52, y + 24 + f * 90, 1, '#ffc57f', 0.9 - f * 0.9);
        }
      }
      const points = [
        0, 42, 10, 26, 29, 18, 55, 16, 83, 20, 108, 30, 130, 31, 141, 23, 145, 11, 162, 6, 178, 10, 167, 22, 151, 26,
        161, 41, 163, 54, 150, 48, 141, 36, 128, 42, 104, 51, 78, 59, 97, 73, 80, 72, 62, 61, 42, 63, 17, 57, 0, 42, 24,
        48, 48, 45, 62, 61, 78, 59, 83, 20, 48, 45, 29, 18, 24, 48,
      ];
      function swim(t) {
        inside(222 - 62 * ease(t / 7), 133 + 6 * sin(t * 1.4), 1.48, 1.48, () => {
          c.rotate((4 * sin(t * 0.9) - 2.86) * rad);
          c.translate(-90, -39);
          const n = (min(1, t / 4.8) * points.length) / 2;
          let px = 0,
            py = 0;
          for (let i = 0; i < points.length / 2; i++) {
            const x = points[2 * i],
              y = points[2 * i + 1] + (x > 118 ? sin(t * 1.6 + x / 40) * 7 : 0);
            if (i > 0 && n > i - 1) {
              const u = min(1, n - i + 1);
              line(px, py, px + u * (x - px), py + u * (y - py), '#affbff', 0.83, 0.82);
            }
            if (n >= i)
              if (i % 4 === 0) spark(x, y, 2.85, '#ecffff');
              else dot(x, y, 1.24, '#e2ffff');
            px = x;
            py = y;
          }
          if (t > 2.5) spark(21, 36, 3.2, '#ffdc9f');
        });
        for (let i = 0; i < 12; i++) {
          const f = (noise[i] + t * 0.21) % 1;
          dot(105 + sin(i) * f * 26, 99 - 68 * f, 1.3, '#bcfbff', sin(f * PI) * ease(t / 3));
        }
      }
      const disc = gradient(-1, 1, '#1e102a', '#4e1b34', '#cc502c');
      function eclipse(t) {
        const v = ease((t - 0.65) / 3.5);
        if (!v) return;
        const r = 76 * (0.75 + v * 0.25);
        inside(195, 273 - 146 * v, 1, 1, () => {
          halo(0, 0, r * 2.65, '#ffa82f', 0.95 * v);
          halo(0, 0, r * 1.45, '#ffeb86', 0.92 * v);
          for (let i = 0; i < 124; i++) {
            const a = (tau * i) / 124 + t * 0.032,
              d = r * (1.08 + noise[i] * 0.49),
              x = cos(a),
              y = sin(a),
              thin = i % 4 !== 0;
            line(r * x, r * y, x * d, y * d, thin ? '#ffe9af' : '#ffe5ae', (thin ? 0.27 : 0.6) * v, thin ? 0.44 : 0.85);
          }
          dot(0, 0, r, '#ffe990', v);
          inside(0, 0, r * 0.967, r * 0.967, () => dot(0, 0, 1, disc, v));
          dot(0, 0, r, '#ffecb2', v, 1.8);
          dot(0, 0, r * 1.14, '#ffdc8f', 0.57 * v, 0.75);
          const arc = new Path2D();
          arc.arc(0, 0, r * 1.24, -158 * rad, -21 * rad);
          path(arc, '#ffdf89', 0.4 * v, 0.6);
          for (let i = 0; i < 7; i++) {
            const a = PI * (1.1 + i * 0.13);
            dot(cos(a) * r * 1.14, sin(a) * r * 1.14, i === 3 ? 2.2 : 1.2, '#ffeab3', v);
          }
          const a = PI * 0.95 * (ease((t - 1.8) / 6) - 1);
          spark(cos(a) * r, sin(a) * r, 6 + 3 * sin(2 * t), '#fff8cf', v);
        });
      }
      const hot = gradient(-100, 65, '#fff6c5', '#ffc54d', '#f66520', '#822333'),
        jewel = gradient(-60, 54, '#ffd873', '#e96d24', '#8b2032', '#380f2b');
      const sun = gradient(-47, 36, '#fffce1', '#fff495', '#ffba31', '#ef5e1c'),
        plume = gradient(0, 155, '#ffef9a', '#f99527', '#ffb546', '#ffd675');
      const crown = new Path2D('M2 4Q28 -50 70 -46Q105 -45 146 -78Q130 -47 94 -32Q51 -16 13 14');
      const firebird = new Path2D(
        'M-1 36C-5 23 -26 8 -14 -6Q-3 -16 -5 -24L-15 -35L-4 -31L-4 -42L2 -32Q10 -33 13 -26L22 -22L10 -21C3 -8 24 1 10 18Z'
      );
      const breast = new Path2D('M0 30Q-11 11 -3 3Q4 -3 4 -14Q5 -6 10 3Q14 11 0 30Z');
      const feathers = Array.from(
        {
          length: 7,
        },
        (_, i) => {
          const end = 108 - 6 * i,
            h = i * 12 - 46,
            p = new Path2D();
          p.moveTo(1, 7);
          p.quadraticCurveTo(33, h - 5, end, h);
          p.quadraticCurveTo(end - 27, h + 18, 5, 14);
          return p;
        }
      );
      function wing(t, side, spread, a) {
        inside(0, 0, side * (0.09 + 0.91 * spread), 0.42 + 0.58 * spread, () => {
          c.rotate((42 * (1 - spread) + sin(t * 2.03) * (8.6 - 6.88 * spread)) * rad);
          for (let j = 0; j <= 12; j++) {
            const q = j / 12,
              x = 181 - 105 * q * q - 23 * q,
              y = 153 * q - 98 + sin(t * 2.3 + j * 0.37) * 3,
              ax = 8 + 62 * (1 - q),
              ay = -3 - 40 * (1 - q);
            const p = new Path2D();
            p.moveTo(3, 3);
            p.bezierCurveTo(ax, ay - 5, x - 38, y + 39 - 27 * q, x, y);
            p.bezierCurveTo(x - 18, y + 42 - 30 * q, ax, ay + 39, 2, 13);
            path(p, j % 2 ? jewel : hot, a);
            path(p, '#ffdf88', a, 0.88);
            if (j % 3 === 0) spark(x, y, 2.4 + 1.5 * sin(t * 2 + j), '#fff0ad', a);
          }
          path(crown, jewel, a);
          path(crown, '#ffdc80', a, 0.6);
          feathers.forEach((p, i) => {
            path(p, i % 2 ? jewel : hot, a);
            path(p, '#ffe8a1', a, 0.66);
          });
        });
      }
      function phoenix(t) {
        const flight = ease((t - 1.35) / 3.8),
          y = 327 - 170.5 * flight + sin(t * 1.9) * 2.2,
          flame = ease((t - 0.15) / 1.5),
          a = ease((t - 1.2) / 1.85),
          spread = ease((t - 1.75) / 3.4);
        reflect(195, 35 + 168 * flight, '#ffbd4a', t, 0.9 * flame);
        reflect(195, 37, '#fff4ae', t, 0.89 * flame);
        for (let i = 0; i < 5; i++) {
          const f = (t * 0.24 + 0.2 * i) % 1;
          oval(195, 318 + f * 83, 9 + f * 160, 27 * f, '#ffd376', flame * (1 - f) * 0.78, 1.3 - f);
        }
        halo(195, 315, 98, '#ff9128', 0.74 * flame);
        for (let i = 0; i < 112; i++) {
          const h = (noise[i + 42] + t * (0.106 + noise[i] * 0.06)) % 1,
            x = 195 + 390 * (noise[i + 127] - 0.5) * (0.21 + 1.14 * h) + 14 * sin(i + 4 * h + t * 0.86);
          const op = flame * sin(h * PI) * (0.65 + 0.32 * sin(t * 3 + i));
          if (i % 9 === 0) spark(x, 319 - h * 288, 2 + noise[i] * 2, '#fff7bd', op);
          else dot(x, 319 - h * 288, 0.5 + noise[i + 7] * 1.1, '#ffdb77', op);
        }
        halo(195, y, 74, '#ffb438', flame);
        spark(195, y, (6 + flame * 7 + 2 * sin(t * 4)) * flame, '#fff9d9');
        if (a > 0)
          inside(195, y, 0.975, 0.975, () => {
            for (let k = -4; k <= 4; k++) {
              const d = k / 4,
                len = max(1, ((310 - y) / 0.975) * (1 - 0.24 * abs(d))),
                z = sin(t * 1.55 + k * 0.24) * 12,
                p = new Path2D();
              p.moveTo(-4, 1);
              p.bezierCurveTo(d * 12 - 10, len * 0.32, d * 68 + z - 8, len * 0.55, d * 24 + z, len);
              p.bezierCurveTo(d * 54 + z + 18, len * 0.59, d * 18 + 3, len * 0.29, 4, 1);
              path(p, plume, 0.72 * a);
              path(p, '#ffe395', 0.65 * a, 0.82);
            }
            wing(t, -1, spread, a);
            wing(t, 1, spread, a);
            path(firebird, sun, a);
            path(firebird, '#fff5ae', a, 1);
            path(breast, '#fff6bf', a);
            dot(8, -26, 1.4, '#6b2928', a);
            spark(0, -50, 4 + ease((t - 4) / 2) * 2, '#fff8c7', a);
          });
        const b = (t - 4.35) / 3.6;
        if (b > 0 && b < 1)
          for (let i = 0; i < 55; i++) {
            const angle = noise[409 + i] * tau,
              d = 390 * (0.21 + 0.33 * noise[i + 26]) * ease(b);
            spark(195 + cos(angle) * d, y + sin(angle) * d * 0.75, noise[i] * 2.8 + 0.6, '#ffeb9b', sin(b * PI) * 0.88);
          }
      }
      const action = [wish, fleet, swim, phoenix][kind];
      return t => {
        c.setTransform(canvas.width / 390, 0, 0, canvas.height / 490, 0, 0);
        fill(0, 0, 390, 490, sky);
        halo(199, 239, 179, glow, 0.24);
        for (let i = 0; i < 186; i++) {
          const x = 390 * noise[i],
            y = 251 * noise[i + 1001],
            a = (0.6 + 0.31 * sin(t * 1.4 + i)) * (1 - y / 310);
          if (i % 19 === 0) spark(x, y, 2.5 + noise[i] * 2, '#fff6e6', a);
          else dot(x, y, 0.25 + noise[i + 2] * 0.85, '#ffffff', a);
        }
        const rising = kind === 0,
          m = rising ? ease((t - 1.6) / 3.4) : 1,
          cx = rising ? 199 : 304;
        if (kind === 3) eclipse(t);
        else {
          const y = rising ? 322 - 195 * m : 74,
            r = rising ? 37 : 16;
          halo(cx, y, r * 3.5, glow, 0.4 * m);
          inside(cx, y, r, r, () => {
            c.rotate(-19 * rad);
            path(crescent, '#fff0ce', m);
          });
        }
        ridges.forEach((p, i) => path(p, pal[3 + i]));
        fill(0, 310, 390, 180, water);
        for (let i = 0; i < 300; i++)
          oval(
            noise[i] * 390 + sin(i + t) * 3,
            310.5 + noise[i + 14] * 180,
            1 + noise[i + 100] * 15,
            0.5,
            i % 2 ? '#070e24' : '#fff4fa',
            0.09
          );
        if (kind !== 3) reflect(cx, 78, glow, t, m * 0.94);
        action(t);
        path(shores[0], '#070b19');
        inside(390, 0, -1, 1, () => path(shores[1], '#070b19'));
        fill(0, 385, 390, 105, shadow);
        for (let i = 0; i < 19; i++)
          halo(
            noise[i + 18] * 390 + 7 * sin(i + t),
            372 + 64 * noise[i + 4] + 5 * sin(i + t),
            3,
            glow,
            0.4 + 0.3 * sin(t + i)
          );
      };
    }
    // Eight taps. Every pause between them must be at most 650 ms.
    // The single draw belongs to the dialog, including rotation and replay.
    const lakeScenes = [
      ['Moonwake', 'A falling star ripples the lake beneath a rising moon', 5.25, 7],
      ['Lantern drift', 'Paper lanterns float up over the lake', 5.05, 7],
      ['Sky swimmer', 'A whale made of stars swims above the mountain peaks', 5.7, 7],
      ['Golden phoenix', 'A firebird spreads its wings against a golden eclipse', 6.2, 9],
    ];
    const lakeTicket = t => (t < 3 ? 0 : t < 6 ? 1 : t < 9 ? 2 : 3);
    function lakeTaps() {
      let prev = -1 / 0,
        n = 0;
      return now => {
        n = now >= prev && now - prev <= 650 ? n + 1 : 1;
        prev = now;
        if (n !== 8) return false;
        n = 0;
        return true;
      };
    }
    const brandTap = lakeTaps(),
      lakeMedia = matchMedia('(prefers-reduced-motion:reduce)');
    const stillLake = () => s.reduce || lakeMedia.matches;
    let lakePlayer = null;
    handlers.lakeTap = () => {
      if (!brandTap(performance.now()) || ui.modal || dragSlider) return true;
      show('lake', {
        kind: lakeTicket(Math.floor(Math.random() * 10)),
      });
      return false;
    };
    handlers.lakePlay = () => lakePlayer?.toggle();
    sheetMap.lake = f => {
      const [name, description] = lakeScenes[f.kind];
      return [
        name,
        '<div class="lakeScene"><canvas role="img" aria-label="' +
          description +
          '" id="lakeFrame" width="780" height="980">' +
          description +
          '</canvas>' +
          (stillLake() ? '' : btn('lakePlay', 'Pause', 'outline full')) +
          '</div>',
      ];
    };
    function leaveLake() {
      if (!lakePlayer) return;
      lakePlayer.stop();
      lakePlayer = null;
    }
    function mountLake() {
      leaveLake();
      const canvas = by('lakeFrame'),
        kind = ui.form.kind;
      const [, caption, still, duration] = lakeScenes[kind],
        button = by('sheet').querySelector('[data-act=lakePlay]');
      const paint = lakeArtist(canvas, kind);
      if (!paint) {
        canvas.replaceWith(document.createTextNode(caption));
        button?.remove();
        return;
      }
      if (stillLake()) {
        paint(still);
        return;
      }
      let elapsed = 0,
        then = null,
        frame = null,
        play = true;
      const cancel = () => {
        if (frame != null) cancelAnimationFrame(frame);
        frame = null;
        then = null;
      };
      function tick(now) {
        frame = null;
        if (!play || document.hidden || !canvas.isConnected || ui.modal !== 'lake') return;
        if (then != null && now - then < 1000 / 60 - 1) {
          frame = requestAnimationFrame(tick);
          return;
        }
        if (then != null) elapsed = Math.min(duration, elapsed + (now - then) / 1000);
        then = now;
        paint(elapsed);
        if (elapsed >= duration) {
          play = false;
          button.textContent = 'Replay';
          return;
        }
        frame = requestAnimationFrame(tick);
      }
      function visible() {
        cancel();
        if (play && !document.hidden) frame = requestAnimationFrame(tick);
      }
      document.addEventListener('visibilitychange', visible);
      lakePlayer = {
        toggle() {
          if (elapsed >= duration) elapsed = 0;
          play = !play;
          button.textContent = play ? 'Pause' : 'Continue';
          visible();
        },
        stop() {
          cancel();
          document.removeEventListener('visibilitychange', visible);
        },
      };
      paint(0);
      visible();
    }
    lakeMedia.addEventListener?.('change', () => {
      if (ui.modal === 'lake') {
        leaveLake();
        modalLast = '';
        render();
      } else if (ui.page === 'lakeGallery') render();
    });
    // Direct review link. Choosing a thumbnail does not change the eight-tap draw.
    screenMap.lakeGallery = () =>
      top('Lake scenes') +
      '<div class="lakeGallery">' +
      lakeScenes
        .map(([name, description, still, duration], i) =>
          btn(
            'previewLake:' + i,
            '<canvas width="390" height="490" aria-hidden="true" data-lake="' +
              i +
              '"></canvas><span>' +
              name +
              '</span><small>' +
              (stillLake() ? 'Still' : duration + ' seconds') +
              '</small>',
            'lakePreview',
            'aria-label="' + name + ' · ' + description + '"'
          )
        )
        .join('') +
      '</div>' +
      info('Tap the Nocturne moon eight times for a random scene.' + (stillLake() ? ' Reduced motion is on.' : ''));
    function paintLakeGallery(view) {
      for (const canvas of view.querySelectorAll('canvas[data-lake]')) {
        const kind = Number(canvas.dataset.lake);
        if (canvas.paintedScene === kind) continue;
        const frame = lakeArtist(canvas, kind);
        if (frame) {
          frame(lakeScenes[kind][2]);
          canvas.paintedScene = kind;
        }
      }
    }
    handlers.previewLake = k => {
      if (ui.page !== 'lakeGallery' || !Object.hasOwn(lakeScenes, k) || !Number.isInteger(+k)) return;
      show('lake', {
        kind: +k,
      });
    };
    // === Motion ===
    // These effects only read the existing simulation. Nothing waits for an
    // animation to finish, including the next gesture, alarm edit or Off command.
    const motionPreference = matchMedia('(prefers-reduced-motion: reduce)');
    const noEffects = () => s.reduce || motionPreference.matches || !Element.prototype.animate;
    const runningEffects = new Map();
    let acknowledgement = null,
      receiptSerial = 0,
      alarmPaint = null;
    function resetPaint(keepInk = false) {
      for (const [el, fx] of runningEffects) {
        if (keepInk && el.classList.contains('tabInk')) continue;
        fx.cancel();
        runningEffects.delete(el);
      }
      by('view')
        .querySelectorAll('[data-retimed]')
        .forEach(el => el.removeAttribute('data-retimed'));
    }
    motionPreference.addEventListener?.('change', () => resetPaint());
    function paintOnce(el, frames, ms) {
      if (!el || noEffects() || document.hidden) return;
      runningEffects.get(el)?.cancel();
      const fx = el.animate(frames, {
        duration: ms,
        easing: 'cubic-bezier(.2,.76,.28,1)',
      });
      runningEffects.set(el, fx);
      const forget = () => {
        if (runningEffects.get(el) === fx) runningEffects.delete(el);
      };
      fx.onfinish = forget;
      fx.oncancel = forget;
    }
    // M1. The requested value belongs to the slider. Only the matching verified
    // remote reading can earn a tick. A ramp has to reach its final point first.
    function noteReceipt(m, key, value) {
      acknowledgement = {
        owner: m,
        device: s.device,
        session: s.session,
        key,
        value,
        ramp: key === 'f' && changingFan?.m === m ? changingFan : null,
        id: ++receiptSerial,
        shown: false,
      };
    }
    function receiptFor(key) {
      const a = acknowledgement,
        m = s.manual;
      if (
        !m ||
        !a ||
        a.owner !== m ||
        a.session !== s.session ||
        a.device !== s.device ||
        !m.verified ||
        !online() ||
        a.key !== key ||
        m[key] !== a.value ||
        s.now >= m.end
      )
        return null;
      if (a.ramp && (changingFan || a.ramp.previous !== a.value || a.ramp.temperature !== m.t)) return null;
      return a;
    }
    function inlineValue(field, value, unit, ordinary) {
      if (ui.page !== 'remote' || !s.manual?.verified || !online()) return ordinary;
      const key = field === 'manual.f' ? 'f' : 't',
        current = s.manual[key];
      const underway = key === 'f' && changingFan?.m === s.manual;
      const a = receiptFor(key),
        prior = underway ? formatVal(current, unit) : '';
      return (
        '<span class="valuePair" data-pair="' +
        key +
        '"' +
        (underway ? ' data-different' : '') +
        '><span class="lastValue" aria-hidden="true">' +
        prior +
        '</span>' +
        (a
          ? '<span class="motionTick" data-receipt="' + a.id + '" aria-hidden="true">' + icon('check') + '</span>'
          : '') +
        ordinary +
        '</span>'
      );
    }
    function previewValue(el, value) {
      if (!s.manual) return false;
      const pair = el.parentNode.querySelector('.valuePair');
      if (!pair) return false;
      const current = s.manual[pair.dataset.pair],
        changed = current !== value;
      if (changed && !pair.hasAttribute('data-different'))
        pair.firstElementChild.textContent = formatVal(current, el.dataset.unit);
      pair.toggleAttribute('data-different', changed);
      return true;
    }
    function confirmPaint() {
      const a = acknowledgement;
      if (!a || a.shown) return;
      if (a.owner !== s.manual || a.session !== s.session || a.device !== s.device || !online()) {
        acknowledgement = null;
        return;
      }
      if (a.ramp && a.ramp === changingFan) return;
      a.shown = true;
      if (ui.page !== 'remote' || ui.modal || !receiptFor(a.key) || document.hidden) return;
      const check = by('view').querySelector('.motionTick[data-receipt="' + a.id + '"]');
      if (!check) return;
      by('actionReadout').textContent =
        a.key === 't' ? 'Temperature confirmed, ' + temp(a.value) : 'Fan confirmed, ' + a.value + '%';
      paintOnce(
        check,
        [
          {
            opacity: 0.3,
            transform: 'scale(.74)',
          },
          {
            opacity: 1,
            transform: 'scale(1)',
          },
        ],
        105
      );
    }
    // M5. Compare what was visible before saving. The first stage and any
    // other unchanged times stay still, even if a different stage was inserted.
    function inlineHistory(p, r) {
      // Conflicts, unsafe edits and unresolved alarms keep the full review.
      return p.type === 'night' && r && r.from !== r.wake && !p.error && !r.held && !r.issue && !heldAlarm();
    }
    function historyShortcut(p) {
      if (p.type !== 'night') return '';
      const r = currentReview(p);
      if (!inlineHistory(p, r)) return '';
      return btn(
        'whatChanged',
        icon('alarm') + '<span>Changes</span>',
        'timeHistory',
        'aria-label="What changed? ' + esc(reviewTitle(r)) + '" title="What changed?"'
      );
    }
    function timeLabels() {
      const view = by('view'),
        labels = new Map();
      const pair = (name, node) => {
        if (node)
          labels.set(name, {
            node,
            text: node.textContent,
          });
      };
      view.querySelectorAll('.nightSummary .wakeOff b').forEach((node, i) => pair('summary' + i, node));
      view
        .querySelectorAll('.nightStrip .bar[data-time-key]')
        .forEach(b => pair('stage:' + b.dataset.timeKey, b.querySelector('.bar-time')));
      pair('alarm', view.querySelector('.alarmQuick time'));
      pair('return', view.querySelector('.stepDials .lockedMeter time'));
      view.querySelectorAll('.stageLabel time').forEach((node, i) => pair('selected' + i, node));
      return labels;
    }
    function saveTimeLabels() {
      resetPaint();
      alarmPaint =
        ui.page === 'tonight' && !s.manual
          ? {
              owner: s,
              run: s.run,
              labels: timeLabels(),
            }
          : null;
    }
    function retimePaint() {
      const old = alarmPaint;
      alarmPaint = null;
      if (!old || old.owner !== s || old.run !== s.run || ui.modal || ui.page !== 'tonight') return;
      for (const [key, { node, text }] of timeLabels()) {
        if (!old.labels.has(key) || old.labels.get(key).text === text) continue;
        node.dataset.retimed = '';
        if (noEffects()) {
          node.dataset.retimed = 'static';
          continue;
        }
        // The mark holds briefly so a person can follow the changed times. Only
        // the first and last 120 ms move. There is no delay on any control.
        const idle = {
          backgroundColor: 'transparent',
          boxShadow: '0 0 0 2px transparent',
        };
        const glow = {
          backgroundColor: 'rgba(178,143,255,.26)',
          boxShadow: '0 0 0 2px rgba(178,143,255,.26)',
        };
        const fx = node.animate(
          [
            {
              ...idle,
              offset: 0,
            },
            {
              ...glow,
              offset: 0.15,
            },
            {
              ...glow,
              offset: 0.85,
            },
            {
              ...idle,
              offset: 1,
            },
          ],
          {
            duration: 800,
            easing: 'linear',
          }
        );
        runningEffects.set(node, fx);
        const clear = () => {
          if (runningEffects.get(node) === fx) {
            runningEffects.delete(node);
            node.removeAttribute('data-retimed');
          }
        };
        fx.onfinish = clear;
        fx.oncancel = clear;
      }
    }
    function motionPaint(prev, now) {
      if (prev.page !== now.page || (s.reduce && runningEffects.size)) resetPaint(prev.owner === s && !noEffects());
      confirmPaint();
      retimePaint();
      if (
        noEffects() ||
        now.page !== 'tonight' ||
        !now.unit ||
        prev.unit === now.unit ||
        prev.owner !== s ||
        prev.page !== now.page ||
        s.run?.type !== 'night' ||
        !reporting() ||
        s.run.untracked
      )
        return;
      // M2. The new command is available immediately. Only its caption fades.
      const dot = by('view').querySelector('.nightStrip .live em');
      paintOnce(
        dot,
        [
          {
            boxShadow: '0 0 0 0 rgba(117,243,195,.7)',
          },
          {
            boxShadow: '0 0 0 7px rgba(117,243,195,0)',
          },
        ],
        150
      );
      paintOnce(
        by('view').querySelector('.nightStop .actionText'),
        [
          {
            opacity: 0.78,
          },
          {
            opacity: 1,
          },
        ],
        110
      );
      paintOnce(
        by('view').querySelector('.airLine .onAir'),
        [
          {
            opacity: 0.72,
          },
          {
            opacity: 1,
          },
        ],
        115
      );
    }
    // === Feedback ===
    // Motion feedback is never part of a BedJet command or a saved programme.
    // M7. Paint inside the control while it is held. Neither the hit target nor
    // the label changes size. The CSS pressed state also works without WAAPI.
    const pressSelector = ':is(#view,#sheet,#header) button[data-act]:enabled';
    let touchLight = null;
    function releaseLight(id, cancel = false) {
      const p = touchLight;
      if (!p || (id != null && p.id !== id)) return;
      touchLight = null;
      if (cancel || !p.el.isConnected || noEffects()) p.fx.cancel();
      else p.fx.play();
    }
    function lightTouch(e) {
      if (
        e.button !== 0 ||
        !e.isPrimary ||
        noEffects() ||
        document.hidden ||
        !window.KeyframeEffect ||
        !('pseudoElement' in KeyframeEffect.prototype)
      )
        return;
      const el = e.target.closest(pressSelector);
      if (!el || el.matches('.summaryEdit,.handle,.colour,.brand,.sampleRow')) return;
      releaseLight(null, true);
      const r = el.getBoundingClientRect();
      if (!r.width || !r.height) return;
      const x = Math.round(e.clientX - r.left),
        y = Math.round(e.clientY - r.top);
      const light = 'radial-gradient(ellipse 86px 52px at ' + x + 'px ' + y + 'px, var(--press-colour), transparent)';
      try {
        const fx = el.animate(
          [
            {
              opacity: 1,
              backgroundImage: light,
            },
            {
              opacity: 0,
              backgroundImage: light,
            },
          ],
          {
            duration: 110,
            easing: 'ease-out',
            pseudoElement: '::after',
          }
        );
        fx.pause();
        fx.currentTime = 0;
        touchLight = {
          id: e.pointerId,
          el,
          fx,
        };
      } catch {
        /* A browser without pseudo-element animation keeps the CSS light. */
      }
    }
    document.addEventListener('pointerdown', lightTouch, {
      passive: true,
      capture: true,
    });
    document.addEventListener('pointerup', e => releaseLight(e.pointerId), true);
    document.addEventListener('pointercancel', e => releaseLight(e.pointerId, true), true);
    window.addEventListener('blur', () => releaseLight(null, true));
    // M8. The live tab and its icon are already selected. Translate only the
    // tint, from the position it reached if another tap interrupted the slide.
    function moveTabInk(from) {
      const nav = by('tabs'),
        old = nav.querySelector('[data-act="tab:' + from + '"] .tabInk');
      const next = nav.querySelector('[aria-current] .tabInk');
      if (!old || !next || old === next || document.hidden) return;
      const a = old.getBoundingClientRect(),
        b = next.parentElement.getBoundingClientRect();
      runningEffects.get(old)?.cancel();
      if (!a.width || !b.width) return;
      const dx = a.left - b.left,
        dy = a.top - b.top;
      if (Math.abs(dx) + Math.abs(dy) < 0.5) return;
      paintOnce(
        next,
        [
          {
            transform: 'translate(' + dx + 'px,' + dy + 'px)',
          },
          {
            transform: 'translate(0,0)',
          },
        ],
        135
      );
    }
    // M9. This is a limit cue while dragging, never an acknowledgement of a send.
    // A held endpoint is one event. No vibration on replay, scroll, or keyboard.
    function clearLimit(el) {
      if (el?.hasAttribute('data-endpoint')) el.removeAttribute('data-endpoint');
    }
    function sliderLimit(el, value, drag) {
      if (!['%', 'temp'].includes(el.dataset.unit) || !el.closest('.meter') || el.disabled) return;
      const edge = value === +el.min ? 'min' : value === +el.max ? 'max' : '';
      if (edge === drag.limit) return;
      const alreadyThere = drag.limit == null && +drag.initial === value;
      drag.limit = edge;
      drag.deferPulse = false;
      if (!edge) {
        clearLimit(el);
        return;
      }
      if (alreadyThere) return;
      el.dataset.endpoint = edge;
      requestLimitPulse(drag);
    }
    function requestLimitPulse(drag) {
      if (
        !drag.touch ||
        drag.touch.vertical ||
        noEffects() ||
        document.hidden ||
        typeof navigator.vibrate !== 'function'
      )
        return;
      // A link opened straight onto a slider may have no activated gesture
      // until pointerup. Defer that first pulse only if still at this stop.
      if (navigator.userActivation?.hasBeenActive === false) {
        drag.deferPulse = true;
        return;
      }
      const t = performance.now();
      if (drag.lastPulse != null && t - drag.lastPulse < 90) return;
      drag.lastPulse = t;
      try {
        navigator.vibrate(9);
      } catch {
        /* The on-screen marker still works. */
      }
    }
    // M10. Keep every control in its original space. Time, live output, timer,
    // Off and Reconnect remain readable. A tap on a sleeping area only reveals it.
    const sideRest = {
      timer: 0,
      owner: null,
      pointer: null,
      keyboard: false,
    };
    const dimClass = 'bedsideRest';
    function stopBedsideIdle() {
      clearTimeout(sideRest.timer);
      sideRest.timer = 0;
      document.documentElement.classList.remove(dimClass);
    }
    function canRest() {
      return (
        ui?.page === 'bedside' &&
        !ui.modal &&
        !document.hidden &&
        !noEffects() &&
        online() &&
        !queue &&
        bedsideWake.state !== 'pending' &&
        reporting() &&
        (!s.manual || s.manual.verified)
      );
    }
    function refreshBedside() {
      stopBedsideIdle();
      if (!canRest() || sideRest.pointer != null || sideRest.keyboard) return;
      sideRest.timer = setTimeout(() => {
        sideRest.timer = 0;
        if (!canRest() || sideRest.pointer != null || sideRest.keyboard || dragSlider || sorting) return;
        // If the user has scrolled down to the wake options, keep the controls
        // available. Dimming must not leave a blank or unusable viewport.
        const view = by('view'),
          bounds = view.getBoundingClientRect();
        for (const selector of ['.bedsideTime', '.bedsideReading h1', '.bedsideActions [data-act=off]']) {
          const r = view.querySelector(selector)?.getBoundingClientRect();
          if (!r || r.top < bounds.top - 0.5 || r.bottom > bounds.bottom + 0.5) return;
        }
        document.documentElement.classList.add(dimClass);
      }, 5000);
    }
    function syncBedsideIdle() {
      const on = ui?.page === 'bedside' && true;
      if (!on) {
        if (sideRest.owner) {
          stopBedsideIdle();
          sideRest.owner = null;
          sideRest.pointer = null;
          sideRest.keyboard = false;
        }
        return;
      }
      if (sideRest.owner !== s) {
        sideRest.owner = s;
        sideRest.keyboard = false;
        sideRest.pointer = null;
        refreshBedside();
      } else if (!canRest()) stopBedsideIdle();
      else if (!sideRest.timer && !document.documentElement.classList.contains(dimClass)) refreshBedside();
    }
    const visibleAction = el => el.closest('.bedsideActions :is([data-act="off"],[data-act="connect"])');
    document.addEventListener(
      'pointerdown',
      e => {
        if (!sideRest.owner || !e.isPrimary) return;
        sideRest.keyboard = false;
        sideRest.pointer = e.pointerId;
        if (!document.documentElement.classList.contains(dimClass) || visibleAction(e.target)) stopBedsideIdle();
      },
      {
        passive: true,
        capture: true,
      }
    );
    function releaseBedside(e) {
      if (sideRest.pointer !== e.pointerId) return;
      sideRest.pointer = null;
      if (!document.documentElement.classList.contains(dimClass)) refreshBedside();
    }
    document.addEventListener('pointerup', releaseBedside, true);
    document.addEventListener('pointercancel', releaseBedside, true);
    document.addEventListener(
      'click',
      e => {
        if (!sideRest.owner || !document.documentElement.classList.contains(dimClass)) return;
        const revealOnly = e.detail !== 0 && by('phone').contains(e.target) && !visibleAction(e.target);
        refreshBedside();
        if (revealOnly) {
          e.preventDefault();
          e.stopImmediatePropagation();
        }
      },
      true
    );
    document.addEventListener(
      'keydown',
      () => {
        if (sideRest.owner) {
          sideRest.keyboard = true;
          stopBedsideIdle();
        }
      },
      true
    );
    document.addEventListener('focusin', e => {
      if (sideRest.owner && e.target.matches(':focus-visible') && sideRest.pointer == null) {
        sideRest.keyboard = true;
        stopBedsideIdle();
      }
    });
    by('view').addEventListener(
      'scroll',
      () => {
        if (sideRest.owner) refreshBedside();
      },
      {
        passive: true,
      }
    );
    // Rotation changes the axis of the tab bar. Discard a partly travelled
    // translation so the tint cannot continue off the new bar.
    window.addEventListener('resize', () => {
      for (const [el, fx] of runningEffects) if (el.classList.contains('tabInk')) fx.cancel();
      if (sideRest.owner) refreshBedside();
    });
    window.addEventListener('blur', () => {
      if (sideRest.owner) {
        sideRest.pointer = null;
        stopBedsideIdle();
      }
    });
    window.addEventListener('focus', () => {
      if (sideRest.owner) refreshBedside();
    });
    motionPreference.addEventListener?.('change', () => {
      releaseLight(null, true);
      if (sideRest.owner) refreshBedside();
    });
    // M11. Only plain success messages take this path. Confirm after persist()
    // and only in this same example, or after a successful local save.
    let pendingSaved = null,
      savedMark = null;
    function clearSavedMark() {
      if (!savedMark) return;
      const { el, original, timer } = savedMark;
      clearTimeout(timer);
      savedMark = null;
      if (el.isConnected && el.hasAttribute('data-saved')) {
        runningEffects.get(el)?.cancel();
        el.innerHTML = original;
        el.removeAttribute('data-saved');
      }
    }
    function savedSetting(message, ...actions) {
      pendingSaved = {
        owner: s,
        example: trial,
        page: ui.page,
        message,
        actions,
      };
    }
    function completeSave() {
      if (
        savedMark &&
        (savedMark.owner !== s || savedMark.page !== ui.page || ui.modal || !savedMark.el.hasAttribute('data-saved'))
      )
        clearSavedMark();
      const save = pendingSaved;
      pendingSaved = null;
      if (!save || save.owner !== s || save.example !== trial || save.page !== ui.page || ui.modal) return;
      if (!trial && (!canSave || nightConflict)) return;
      clearSavedMark();
      const view = by('view'),
        bounds = view.getBoundingClientRect();
      let el = null;
      for (const key of save.actions) {
        const control = Array.from(view.querySelectorAll('button[data-act]')).find(b => b.dataset.act === key);
        const icon = control?.querySelector('svg'),
          r = icon?.getBoundingClientRect();
        if (r?.width && r.top >= bounds.top && r.bottom <= bounds.bottom) {
          el = icon;
          break;
        }
      }
      if (!el) {
        const mark = by('header').querySelector('.brand .mark svg');
        el = mark?.getClientRects().length ? mark : by('tabs').querySelector('[aria-current] svg');
      }
      if (!el) return tip(save.message);
      by('actionReadout').replaceChildren(document.createTextNode((trial ? 'In this example. ' : '') + save.message));
      const original = el.innerHTML;
      el.innerHTML = icons.check;
      el.dataset.saved = '';
      savedMark = {
        el,
        original,
        owner: s,
        page: ui.page,
        timer: setTimeout(clearSavedMark, 1250),
      };
      paintOnce(
        el,
        [
          {
            opacity: 0.55,
          },
          {
            opacity: 1,
          },
        ],
        110
      );
    }
    function resetFeedback() {
      releaseLight(null, true);
      clearSavedMark();
      pendingSaved = null;
      by('tabs')
        .getAnimations?.({
          subtree: true,
        })
        .forEach(fx => fx.cancel());
      document.querySelectorAll('input[data-endpoint]').forEach(clearLimit);
      stopBedsideIdle();
    }
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) {
        sideRest.pointer = null;
        resetFeedback();
      } else if (sideRest.owner) refreshBedside();
    });
    window.addEventListener('pagehide', resetFeedback);
    // === Events and start-up ===
    function setField(key, value) {
      const method = fields[key];
      if (method) {
        method(value);
        return;
      }
      let [base, ...parts] = key.split('.'),
        obj = base === 's' ? s : base === 'ui' ? ui : base === 'f' ? ui.form : null;
      if (!obj || !parts.length) return;
      while (parts.length > 1) obj = obj[parts.shift()];
      const prop = parts[0];
      obj[prop] = value;
      if (base === 'f' && ui.form.x) {
        const x = ui.form.x;
        if (x.mode) x.d = Math.min(x.d, maxTime(x.mode, x.t, x.f));
      }
      if (key.startsWith('ui.nap.')) syncNapDraft(['opening', 'fill', 'tail', 'kind'].includes(prop));
      if (key.startsWith('ui.editor.') && ui.editor) {
        let p = ui.editor,
          m = p.mid;
        for (const attr of ['f', 'to', 'quietFan']) m[attr] = clamp(m[attr], p.min, p.max);
      }
      if (key === 's.durationWidth') ui.focus = null;
      if (key === 'ui.editor.name') {
        const p = ui.editor,
          disabled = !value.trim() || !!compile(p, p.bed, nextAt(p.bed, p.usual)).error;
        by('view')
          .querySelectorAll('[data-act="profileSave"],[data-act="saveCopy"]')
          .forEach(b => {
            b.disabled = disabled;
          });
      }
    }
    function typed(v) {
      if (v === 'true' || v === 'false') return v === 'true';
      if (v !== '' && /^-?\d+(\.\d+)?$/.test(v)) return Number(v);
      return v;
    }
    function openPage(k) {
      if (k === 'auto') {
        ui.auto = copy(s.auto);
        if (!s.auto.enabled && !s.auto.configured) ui.auto.fallback = 'ask';
      }
      if (k === 'week') {
        ui.reviewDay = 4;
        ui.weekPick = s.weekly[4];
      }
      if (k === 'restore') {
        ui.restoreFrom = 'full';
        ui.restoreKind = 'full';
        ui.strategy = 'copy';
        ui.importId = null;
        ui.reading = null;
        ui.upload = null;
        ui.uploadTitle = '';
        ui.profileOnly = false;
        ui.fileIssue = '';
      }
      if (k === 'csv') {
        ui.rec = 'example';
        ui.rev = 0;
        ui.historyType = 'initial';
      }
      if (k === 'ticket' && ui.page !== 'ticket') {
        ui.ticketTime = s.ticket ? tod(s.ticket.at) : 900;
        if (ui.page !== 'nap') openNapDraft(true);
      }
      if (k === 'recap') {
        ui.recapDays = 7;
        ui.recapExpanded = false;
      }
      if (k === 'history') {
        ui.allRecords = false;
        ui.historyPos = 0;
        ui.probe = null;
      }
      if (tabs.some(([t]) => t === k)) goTab(k);
      else changePage(k);
    }
    Object.assign(handlers, {
      tab: goTab,
      page: openPage,
      back: backPage,
      close: closeSheet,
      pick: (k, v) => setField(k, typed(v)),
    });
    function act(raw) {
      if (!raw) return;
      const [name, ...args] = raw.split(':');
      ui.sheetAlert = '';
      if (!Object.hasOwn(handlers, name)) throw Error('Unknown action ' + name);
      const handled = handlers[name](...args);
      if ((name === 'chartStep' && handled) || (name === 'lakeTap' && handled) || name === 'lakePlay') return;
      if (name === 'inspectTime' || name === 'findFan') return;
      if (name === 'seek' && ui.modal === 'rehearse') return syncRehearsal();
      render();
    }
    let changing = false,
      dragSlider = null;
    // Removing a focused range can synchronously fire a second change while
    // the first one is repainting. The guard is per control and per dispatch.
    const committingRanges = new WeakSet();
    const adjustmentKeys = ['ArrowLeft', 'ArrowRight', 'ArrowDown', 'ArrowUp', 'Home', 'End', 'PageDown', 'PageUp'];
    function trackDrag(el, source) {
      if (!el.dataset.field || el.type !== 'range' || el.disabled || dragSlider) return;
      dragSlider = {
        el,
        source,
        initial: el.value,
        changed: false,
        identity: releaseIdentity(el.dataset.field),
      };
      changing = true;
    }
    function endDrag(source, cancel = false) {
      if (!dragSlider || dragSlider.source !== source) return;
      const gesture = dragSlider,
        { el, initial, changed, identity } = gesture;
      dragSlider = null;
      changing = false;
      if (!el.isConnected) return;
      clearLimit(el);
      if (cancel) {
        el.value = initial;
        if (el.dataset.field === 'rehearse.at') return syncRehearsal();
        render();
        return;
      }
      if (changed && el.value !== initial) {
        if (!releaseOK(el.dataset.field, identity)) {
          el.value = initial;
          committingRanges.add(el);
          try {
            return render();
          } finally {
            committingRanges.delete(el);
          }
        }
        if (gesture.deferPulse && gesture.limit) requestLimitPulse(gesture);
        el.dispatchEvent(
          new Event('change', {
            bubbles: true,
          })
        );
      }
    }
    // Some mobile browsers wait for a long drag before updating a range.
    // Preserve native taps, keyboard and vertical scrolling. Fill in the fine
    // horizontal movements, keeping the same preview and single release path.
    function slideTouch(e) {
      const drag = dragSlider,
        point = drag?.touch;
      if (!point || drag.source !== e.pointerId || point.vertical) return;
      const dx = Math.abs(e.clientX - point.x),
        dy = Math.abs(e.clientY - point.y);
      if (!point.moving) {
        if (dy > dx && dy >= 5) {
          point.vertical = true;
          return;
        }
        if (dx < 3 || dx <= dy) return;
        point.moving = true;
      }
      const el = drag.el,
        before = el.value;
      const fraction = clamp((e.clientX - point.left) / point.width, 0, 1);
      el.value = +el.min + fraction * (el.max - el.min);
      point.value = el.value;
      if (el.value !== before)
        el.dispatchEvent(
          new Event('input', {
            bubbles: true,
          })
        );
    }
    document.addEventListener(
      'pointerdown',
      e => {
        const el = e.target;
        if (e.button !== 0 || el.type !== 'range' || dragSlider) return;
        trackDrag(el, e.pointerId);
        if (dragSlider && e.pointerType === 'touch' && el.closest('.meter')) {
          const { left, width } = el.getBoundingClientRect();
          const thumb = parseFloat(getComputedStyle(el).getPropertyValue('--thumb-size')) || 25;
          if (width <= thumb) return;
          const track = width - thumb,
            origin = left + thumb / 2;
          const centre = origin + (track * (el.value - el.min)) / (el.max - el.min);
          // Keep the point grabbed on the thumb, even a few pixels off-centre.
          const grip = e.clientX - centre;
          dragSlider.touch = {
            x: e.clientX,
            y: e.clientY,
            left: origin + (Math.abs(grip) <= thumb / 2 ? grip : 0),
            width: track,
          };
        }
      },
      true
    );
    document.addEventListener('pointermove', slideTouch, {
      capture: true,
      passive: true,
    });
    document.addEventListener('keydown', e => {
      const el = e.target;
      if (el.type !== 'range' || !adjustmentKeys.includes(e.key)) return;
      trackDrag(el, 'keyboard');
      if (+el.dataset.floor > 0 && ['ArrowLeft', 'ArrowDown'].includes(e.key) && +el.value === +el.dataset.floor) {
        e.preventDefault();
        el.value = '0';
        el.dispatchEvent(
          new Event('input', {
            bubbles: true,
          })
        );
      }
    });
    document.addEventListener('keydown', e => {
      if (ui.modal || ui.page !== 'tonight' || e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) return;
      const b = e.target.closest('.nightStrip .bar');
      if (e.key === 'Escape' && by('stepEditor') && !by('stepEditor').hidden && !dragSlider) {
        const button =
          by('view').querySelector('.nightStrip .bar.selected') || by('view').querySelector('.nightStrip .bar');
        e.preventDefault();
        if (ui.mini) ui.mini = null;
        else closeStep();
        render();
        button?.focus({
          preventScroll: true,
        });
        return;
      }
      if (!b) return;
      const next = {
        ArrowRight: b.nextElementSibling,
        ArrowLeft: b.previousElementSibling,
        Home: b.parentElement.firstElementChild,
        End: b.parentElement.lastElementChild,
      }[e.key];
      if (next) {
        e.preventDefault();
        next.focus({
          preventScroll: true,
        });
        next.scrollIntoView({
          block: 'nearest',
          inline: 'nearest',
          behavior: 'instant',
        });
      }
    });
    document.addEventListener('keyup', e => {
      if (adjustmentKeys.includes(e.key)) endDrag('keyboard');
    });
    document.addEventListener('click', e => {
      const b = e.target.closest('button[data-act]');
      if (!b || b.disabled) return;
      act(b.dataset.act);
    });
    document.addEventListener('input', e => {
      const el = e.target,
        k = el.dataset.field;
      if (!k) return;
      if (el.type === 'range') {
        if (dragSlider?.el === el) {
          dragSlider.changed = true;
          // A delayed native input must not snap a dragged thumb to its centre.
          if (dragSlider.touch?.moving) el.value = dragSlider.touch.value;
        }
        const out = el.parentNode.querySelector('output'),
          floor = +el.dataset.floor || 0;
        if (+el.value > 0 && +el.value < floor) el.value = floor;
        const v = +el.value;
        el.parentNode.style.setProperty('--pct', (100 * (v - el.min)) / (el.max - el.min) + '%');
        if (out) out.textContent = formatVal(v, el.dataset.unit);
        el.setAttribute('aria-valuetext', formatVal(v, el.dataset.unit));
        changing = true;
        if (k === 'rehearse.at') paintRehearsal(el, v);
        if (dragSlider?.el === el) sliderLimit(el, v, dragSlider);
        if (k === 'manual.f' || k === 'manual.t') if (!previewValue(el, v) && k === 'manual.f') previewReceipt(v);
      } else if (el.type === 'text') setField(k, el.value);
    });
    document.addEventListener('change', e => {
      const el = e.target,
        k = el.dataset.field;
      if (!k || el.type === 'text' || !el.isConnected || committingRanges.has(el)) return;
      if (k === 'durationEdit') {
        if (!el.value || !el.checkValidity()) {
          showError('Enter a whole number from 1 to ' + el.max + '.');
          return render();
        }
        ui.sheetAlert = '';
        setField(el.dataset.dest, Number(el.value));
        return render();
      }
      if (el.type === 'range' && dragSlider?.el === el) {
        dragSlider.changed = true;
        return;
      }
      if (el.type === 'range' && el.value === el.defaultValue) {
        changing = false;
        return;
      }
      if (el.type === 'range' && +el.value > 0 && +el.value < +el.dataset.floor) el.value = el.dataset.floor;
      ui.sheetAlert = '';
      changing = false;
      if (el.type === 'time' && !el.value) return render();
      const range = el.type === 'range';
      if (range) committingRanges.add(el);
      try {
        setField(k, el.type === 'time' ? mins(el.value) : el.type === 'checkbox' ? el.checked : typed(el.value));
        if (k === 'rehearse.at') return syncRehearsal();
        render();
      } finally {
        if (range) committingRanges.delete(el);
      }
    });
    document.addEventListener('pointercancel', e => endDrag(e.pointerId, true), true);
    document.addEventListener(
      'pointerup',
      e => {
        slideTouch(e);
        endDrag(e.pointerId, !!dragSlider?.touch?.vertical);
      },
      true
    );
    window.addEventListener('blur', () => {
      if (dragSlider) endDrag(dragSlider.source, true);
      clearHold();
    });
    by('view').addEventListener('scroll', pin, {
      passive: true,
    });
    by('modal').addEventListener('cancel', e => {
      e.preventDefault();
      closeSheet();
      render();
    });
    by('modal').addEventListener('click', e => {
      if (e.target === by('modal')) {
        closeSheet();
        render();
      }
    });
    window.addEventListener('popstate', () => {
      backSync = true;
      try {
        if (dirtyEditor() && !ui.modal) backPage();
        else if (ui.page === 'tonight' && !ui.modal && ui.mini) ui.mini = null;
        else if (ui.page === 'tonight' && !ui.modal && by('stepEditor') && !by('stepEditor').hidden) closeStep();
        else if (trial && !ui.modal && !ui.trail.length && ui.page === ui.tab) returnTrial();
        else backPage();
        render();
      } finally {
        backSync = false;
      }
      if (ui.modal || ui.trail.length || ui.page !== 'tonight' || trial || ui.mini || ui.stepKey != null) markHistory();
    });
    let lastW = innerWidth;
    window.addEventListener('resize', () => {
      if (lastW !== innerWidth) {
        lastW = innerWidth;
        render();
      } else pin();
    });
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) {
        if (dragSlider) endDrag(dragSlider.source, true);
        if (queue?.intent) leaveRemote();
        if (playing) ui.hiddenClock = true;
        playing = false;
        persist();
      } else render();
    });
    window.addEventListener('pagehide', () => {
      cancelFan();
      if (queue) leaveRemote();
      persist();
    });
    setInterval(() => {
      if (
        !playing ||
        document.hidden ||
        ui.modal ||
        ui.mini ||
        changing ||
        dragSlider ||
        sorting ||
        queue ||
        document.activeElement.matches('input:not([type=range]),textarea,select')
      )
        return;
      stepClock(1);
      render();
    }, 1000);
    showFanProgress = () => {
      if (
        changing ||
        sorting ||
        holdTarget ||
        ui.modal ||
        document.hidden ||
        document.activeElement.matches('input:not([type=range]),textarea,select')
      ) {
        persist();
        return;
      }
      if (ui.page === 'remote' || ui.page === 'tonight' || ui.page === 'widgets' || ui.page === 'bedside') render();
      else persist();
    };
    fields['s.gradual'] = v => {
      if (!v && changingFan) {
        cancelFan();
        journal('Gradual change stopped', 'Current fan · ' + s.manual.f + '%');
      }
      s.gradual = v;
    };
    window.addEventListener('storage', e => {
      if (e.key !== STORE && e.key !== SNAP && e.key !== null) return;
      if (newerLocal(true)) showStorageState();
    });
    sheetMap.savedNight = () => [
      'Open the saved night?',
      info('This will replace the temporary night in this tab with the latest saved demo.') +
        btn('useSavedNight', 'Open saved night', 'solid full') +
        btn('close', 'Keep this tab', 'outline full'),
    ];
    handlers.savedNight = () => show('savedNight');
    handlers.useSavedNight = () => {
      if (trial || !nightConflict) return;
      if (queue) abandon('Reloaded.');
      cancelFan();
      clearStageUndo();
      playing = false;
      closeSheet();
      serial = 0;
      backupData = partialData = null;
      s = fresh();
      ui = newUI();
      loadLocal();
      ui.scrollPage = 0;
      by('toast').textContent = '';
      setPath('?app=tonight');
    };
    ui = newUI();
    loadLocal();
    startRoute();
    render();
  } catch (error) {
    console.error(error);
    const banner = document.getElementById('loading');
    if (banner) banner.textContent = 'The controls could not open. Reload the page to try again.';
  }
})();
