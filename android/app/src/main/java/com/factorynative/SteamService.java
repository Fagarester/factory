package com.factorynative;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The saves' sync with Steam Cloud, outside the game's process: a save made just before the game was closed still gets
 * there. Lives only while something is to do: connects, compares, moves what differs, disconnects, stops. Without a
 * network it asks Android to be called when there is one (Retry). What goes on is told by broadcasts (SteamSign).
 */
public final class SteamService extends Service {
    static final String STATE = "com.factorynative.STEAM_STATE";
    /** States: DOWN and UP while saves move, LOOK while comparing, DONE, OFFLINE (it will be tried again), ASK (conflicts), DENIED (sign in again), LOGIN (the game's own sign-in came), UPDATE (name: a newer version), PLAN (name: "version|1 with Space Age|bytes", -1: could not be told). */
    static final int LOOK = 0, DOWN = 1, UP = 2, DONE = 3, OFFLINE = 4, ASK = 5, DENIED = 6, LOGIN = 7, UPDATE = 8, PLAN = 9, ACHIEVEMENTS = 10, UNLOCKED = 11;
    private static final String CHANNEL = "steam";
    private static final int ID = 0x4E05, JOB = 0x4E06;
    private static final long SETTLE = 2500;  // ms after a save: several in a row go together, the file is whole

    /** Asks for a sync now (from either process); why: for the log. */
    static void sync(Context c, String why) {
        sync(c, why, null);
    }

    static void sync(Context c, String why, String choices) {
        if (!SteamAccount.syncOn(c)) return;
        Intent i = new Intent(c, SteamService.class).putExtra("why", why);
        if (choices != null) i.putExtra("choices", choices);
        try {
            c.startForegroundService(i);
        } catch (RuntimeException e) {
            later(c);
        }
    }

    static final long NOT_OWNED = -2;  // in the place of the bytes: the account has not bought it

    /** What another version of the game would take: told by PLAN. */
    static void plan(Context c, String version, boolean spaceAge) {
        try {
            c.startForegroundService(new Intent(c, SteamService.class).putExtra("plan", version).putExtra("spaceAge", spaceAge));
        } catch (RuntimeException e) {
            android.util.Log.w("FNative", "Steam plan: " + e);
        }
    }

    /** The account's achievements anew (SteamAwards): told by ACHIEVEMENTS, with what went wrong or nothing. */
    static void achievements(Context c) {
        try {
            c.startForegroundService(new Intent(c, SteamService.class).putExtra("achievements", Locale.getDefault().getLanguage()));
        } catch (RuntimeException e) {
            android.util.Log.w("FNative", "Steam achievements: " + e);
        }
    }

    /** What the game has given and Steam is to know (SteamAwards.gained): kept until Steam has it; told by UNLOCKED. last: the game ends. */
    static void unlock(Context c, boolean last) {
        try {
            c.startForegroundService(new Intent(c, SteamService.class).putExtra("unlock", true).putExtra("last", last));
        } catch (RuntimeException e) {
            android.util.Log.w("FNative", "Steam unlock: " + e);  // at the next start of the game
        }
    }

    private static void later(Context c) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (s != null) s.schedule(new JobInfo.Builder(JOB, new ComponentName(c, Retry.class)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(20000).setBackoffCriteria(60000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build());
    }

    /** Called by Android when a network is back. */
    public static final class Retry extends android.app.job.JobService {
        @Override
        public boolean onStartJob(android.app.job.JobParameters p) {
            sync(this, "network");
            return false;
        }

        @Override
        public boolean onStopJob(android.app.job.JobParameters p) {
            return true;
        }
    }

    private final Object lock = new Object();
    private boolean asked;           // another sync is wanted
    private boolean fresh;           // from the game's start, the sign-in or the button: look for a new version too
    private Thread worker;
    private final Map<String, SteamSaves.Choice> choices = new HashMap<>();
    private PowerManager.WakeLock cpu;
    private static volatile String holding;  // a download runs in this process (SteamSetup): kept alive for it

    /** Keeps the process going for a download on screen, its text in the notification; null: over. */
    static void hold(Context c, String text) {
        holding = text;
        Intent i = new Intent(c, SteamService.class).putExtra("hold", true);
        try {
            c.startForegroundService(i);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "Steam", NotificationManager.IMPORTANCE_LOW));
        cpu = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fnative:steam");
        cpu.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        startForeground(ID, new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_cloud)
                .setContentTitle("Steam").setContentText(holding != null ? holding : Tr.t("Синхронизация сохранений")).setOngoing(true).build());
        if (i != null && i.getBooleanExtra("hold", false)) {
            if (holding != null) cpu.acquire(6 * 3600 * 1000L);
            else end();
            return START_NOT_STICKY;
        }
        if (i != null && i.getStringExtra("plan") != null) {
            synchronized (lock) {
                planning++;
            }
            new Thread(() -> plan(i.getStringExtra("plan"), i.getBooleanExtra("spaceAge", false)), "steam-plan").start();
            return START_NOT_STICKY;
        }
        if (i != null && i.getBooleanExtra("unlock", false)) {
            synchronized (lock) {
                planning++;
            }
            cpu.acquire(30 * 60 * 1000L);  // the game may be gone and the screen off
            new Thread(() -> unlockAll(i.getBooleanExtra("last", false)), "steam-unlock").start();
            return START_NOT_STICKY;
        }
        if (i != null && i.getStringExtra("achievements") != null) {
            synchronized (lock) {
                planning++;
            }
            new Thread(() -> awards(i.getStringExtra("achievements")), "steam-awards").start();
            return START_NOT_STICKY;
        }
        String c = i == null ? null : i.getStringExtra("choices");
        synchronized (lock) {
            if (c != null)
                try {
                    JSONObject o = new JSONObject(c);
                    for (java.util.Iterator<String> k = o.keys(); k.hasNext(); ) {
                        String n = k.next();
                        choices.put(n, SteamSaves.Choice.valueOf(o.getString(n)));
                    }
                } catch (org.json.JSONException | IllegalArgumentException ignored) {
                }
            asked = true;
            String why = i == null ? "" : String.valueOf(i.getStringExtra("why"));
            fresh |= why.equals("start") || why.equals("signed in") || why.equals("button");
            if (worker == null) {
                cpu.acquire(30 * 60 * 1000L);
                worker = new Thread(this::work, "steam-sync");
                worker.setPriority(Thread.MIN_PRIORITY);  // the game first
                worker.start();
            } else lock.notifyAll();
        }
        android.util.Log.i("FNative", "Steam sync asked: " + (i == null ? "-" : i.getStringExtra("why")));
        return START_NOT_STICKY;
    }

    private void end() {
        synchronized (lock) {
            if (worker != null || holding != null || planning > 0) return;
            if (cpu.isHeld()) cpu.release();
            stopForeground(true);
            stopSelf();
        }
    }

    private int planning;

    private void plan(String version, boolean spaceAge) {
        long bytes = -1;
        SteamLink.Key key = SteamAccount.key(this);
        if (key != null)
            try (SteamLink link = SteamLink.open(SteamAccount.device())) {
                link.logOn(key);
                SteamDepot d = new SteamDepot(link);
                bytes = SteamSetup.updateBytes(d, d.info(SteamCloudFiles.APP), saves(this).getParentFile(), version, spaceAge);
            } catch (SteamDepot.NotOwned e) {
                bytes = NOT_OWNED;
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                android.util.Log.w("FNative", "Steam plan: " + e);
            }
        tell(PLAN, version + "|" + (spaceAge ? 1 : 0) + "|" + bytes);
        synchronized (lock) {
            planning--;
        }
        end();
    }

    private static final Object UNLOCKING = new Object();

    private static final long GAP = 60000;  // between the counters; Steam wants them in minutes, not seconds
    private static long countersAt;
    private static String failed;            // said in the log already

    /** last: the game has ended, the counters do not wait. */
    private void unlockAll(boolean last) {
        synchronized (UNLOCKING) {  // one after another
            for (int tries = 0; tries < 3; tries++) {
                SteamLink.Key key = SteamAwards.sends(this) ? SteamAccount.key(this) : null;
                java.util.Set<String> names = SteamAwards.queue(this).names(SteamQueue.GO);
                Map<String, Integer> counters = last || countersAt == 0 || android.os.SystemClock.elapsedRealtime() - countersAt >= GAP ? SteamAwards.counters(this) : new HashMap<>();
                if (key == null || names.isEmpty() && counters.isEmpty()) break;
                try {
                    if (network() == null) throw new IOException("no network");
                    try (SteamLink link = SteamLink.open(SteamAccount.device())) {
                        link.logOn(key);
                        for (String name : names) unlockOne(link, name);
                        if (!counters.isEmpty()) {
                            int up = SteamAchievements.store(link, counters);
                            countersAt = android.os.SystemClock.elapsedRealtime();
                            if (up > 0) {
                                SteamAwards.log(this, "counters: " + up + " went up in Steam");
                                SteamAwards.kept(this).setLastModified(0);
                                tell(UNLOCKED, "=");
                            }
                            SteamAwards.countersSent(this, counters);
                        }
                    }
                    failed = null;
                    break;  // what came meanwhile has its own call
                } catch (SteamLink.Denied e) {
                    SteamAwards.log(this, "not sent, sign in again: " + e.getMessage());
                    SteamAccount.expired(this);  // what waits goes after the sign-in
                    tell(DENIED, null);
                    break;
                } catch (IOException | RuntimeException | OutOfMemoryError e) {
                    if (e instanceof SteamLink.Lost && tries < 2) continue;
                    String why = String.valueOf(e.getMessage());
                    if (!why.equals(failed)) SteamAwards.log(this, "not sent, again later: " + why);
                    failed = why;
                    if (!SteamAwards.queue(this).names(SteamQueue.GO).isEmpty()) tell(UNLOCKED, null);  // the counters wait without a word
                    break;
                }
            }
        }
        synchronized (lock) {
            planning--;
        }
        end();
    }

    private void unlockOne(SteamLink link, String name) throws IOException {
        try {
            boolean fresh = SteamAchievements.unlock(link, name);
            SteamAwards.queue(this).remove(SteamQueue.GO, name);
            SteamAwards.log(this, name + ": " + (fresh ? "Steam has it now" : "Steam had it already"));
            SteamAwards.kept(this).setLastModified(0);  // the list is old now
            tell(UNLOCKED, name);
        } catch (SteamAchievements.Refused e) {  // the others go on
            SteamAwards.log(this, name + ": not sent" + (e.unknown ? ": " : ", again later: ") + e.getMessage());
            if (e.unknown) SteamAwards.queue(this).remove(SteamQueue.GO, name);
        }
    }

    /** The network with the internet, or null. */
    private NetworkCapabilities network() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        NetworkCapabilities net = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        return net != null && net.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ? net : null;
    }

    private void awards(String language) {
        String why = null;
        SteamLink.Key key = SteamAccount.key(this);
        if (key != null) synchronized (UNLOCKING) {  // what is being sent first: it is in the list then
            try (SteamLink link = SteamLink.open(SteamAccount.device())) {
                link.logOn(key);
                SteamAwards.load(this, link, language);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                android.util.Log.w("FNative", "Steam achievements: " + e);
                why = String.valueOf(e.getMessage());
            }
        }
        tell(ACHIEVEMENTS, why);
        synchronized (lock) {
            planning--;
        }
        end();
    }

    private void work() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        while (true) {
            Map<String, SteamSaves.Choice> answers;
            boolean look;
            try {
                Thread.sleep(SETTLE);
            } catch (InterruptedException ignored) {
            }
            synchronized (lock) {
                if (!asked) {
                    worker = null;
                    break;
                }
                asked = false;
                look = fresh;
                fresh = false;
                answers = new HashMap<>(choices);
                choices.clear();
            }
            once(answers, look);
        }
        end();
    }

    private void once(Map<String, SteamSaves.Choice> answers, boolean look) {
        SteamLink.Key key = SteamAccount.key(this);
        if (key == null || !SteamAccount.syncOn(this)) {
            if (key == null) tell(DENIED, null);
            return;
        }
        NetworkCapabilities net = network();
        if (net == null) {
            tell(OFFLINE, null);
            later(this);
            return;
        }
        boolean free = net.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        tell(LOOK, null);
        try (SteamLink link = SteamLink.open(SteamAccount.device())) {
            link.logOn(key);
            File game = saves(this).getParentFile();
            if (gameLogin(this, link, game)) tell(LOGIN, null);
            if (look) newVersion(link, game);
            SteamSaves.Result r = run(this, link, saves(this), free || SteamAccount.autosavesAnywhere(this), answers, (up, name) -> tell(up ? UP : DOWN, name));
            android.util.Log.i("FNative", "Steam sync: " + r.up + " up, " + r.down + " down, " + r.conflicts.size() + " conflicts" + (r.waits ? ", autosaves wait for Wi-Fi" : ""));
            tell(r.conflicts.isEmpty() ? DONE : ASK, null);
            if (SteamAwards.sends(this) && SteamAwards.countersFile(this).isFile()) unlock(this, false);  // written with the save
        } catch (SteamLink.Denied e) {
            android.util.Log.w("FNative", "Steam: " + e.getMessage());
            SteamAccount.expired(this);
            tell(DENIED, null);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            android.util.Log.w("FNative", "Steam sync: " + e);
            String why = e instanceof SteamSaves.NoRoom ? String.format(java.util.Locale.ROOT, Tr.t("не хватает места, освободи ещё %d МБ"), (((SteamSaves.NoRoom) e).lack >> 20) + 1) : String.valueOf(e.getMessage());
            SteamAccount.prefs(this).edit().putString("lastError", why).commit();
            tell(OFFLINE, null);
            if (!(e instanceof SteamSaves.NoRoom)) later(this);  // a network does not make room
        }
    }

    /** The game's own sign-in by this account, when it has none (at most once a day); true: it is new. */
    static boolean gameLogin(Context c, SteamLink link, File game) {
        android.content.SharedPreferences p = SteamAccount.prefs(c);
        if (FactorioLogin.signedIn(c, game) || System.currentTimeMillis() - p.getLong("gameKeyAt", 0) < 24 * 3600 * 1000L && SteamAccount.game(c) != null) return false;
        String name = p.getString("gameWantName", null);  // chosen in the menu: the account has none yet
        try {
            SteamAccount.keepGame(c, name != null ? FactorioLogin.create(link, name) : FactorioLogin.fetch(link));
            p.edit().remove("gameError").commit();
            android.util.Log.i("FNative", "Factorio sign-in: got");
            return true;
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("FNative", "Factorio sign-in: " + e);
            p.edit().putString("gameError", String.valueOf(e.getMessage())).commit();
            return false;
        } finally {
            if (name != null) p.edit().remove("gameWantName").commit();
        }
    }

    private void newVersion(SteamLink link, File game) {
        try {
            SteamDepot d = new SteamDepot(link);
            in.dragonbra.javasteam.types.KeyValue info = d.info(SteamCloudFiles.APP);
            String have = SteamUpdate.installed(game), now = SteamUpdate.newest(info);
            boolean newer = SteamUpdate.fromSteam(game) && have != null && now != null && SteamSetup.compare(now, have) > 0;
            android.content.SharedPreferences p = SteamAccount.prefs(this);
            // for the menu's choice of one
            p.edit().putString("versions", String.join(",", SteamSetup.versions(info))).putString("newest", now).putBoolean("ownsSpaceAge", SteamSetup.ownsSpaceAge(d)).commit();
            String pair = have + ">" + now + (SteamUpdate.spaceAge(game) ? "+" : "");
            if (newer && !pair.equals(p.getString("newVersionPair", null)))  // the lists of files are loaded once a version
                p.edit().putLong("newVersionBytes", SteamSetup.updateBytes(d, info, game, now, SteamUpdate.spaceAge(game))).putString("newVersionPair", pair).commit();
            p.edit().putString("newVersion", newer ? now : null).commit();
            if (newer) tell(UPDATE, now);
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("FNative", "Steam, the versions: " + e);
        }
    }

    /** One sync over a link logged on; what it found is written down for the menu (time, conflicts). */
    static SteamSaves.Result run(Context c, SteamLink link, File saves, boolean autosaves, Map<String, SteamSaves.Choice> answers, SteamSaves.Watcher w) throws IOException {
        return run(c, link, saves, autosaves, answers, w, new java.util.concurrent.atomic.AtomicBoolean(), 0);
    }

    /** stop: ends its downloads; leave: bytes of free space not to touch. */
    static SteamSaves.Result run(Context c, SteamLink link, File saves, boolean autosaves, Map<String, SteamSaves.Choice> answers, SteamSaves.Watcher w,
                                 java.util.concurrent.atomic.AtomicBoolean stop, long leave) throws IOException {
        SteamSaves s = new SteamSaves(saves, SteamAccount.state(c));
        s.spare += leave;
        SteamSaves.Result r = s.sync(new SteamCloudFiles(link, SteamAccount.device(), SteamAccount.client(c), stop), autosaves, answers, w);
        JSONArray a = new JSONArray();
        try {
            for (SteamSaves.Conflict x : r.conflicts)
                a.put(new JSONObject().put("name", x.here.name).put("hereTime", x.here.time).put("hereSize", x.here.size)
                        .put("thereTime", x.there.time).put("thereSize", x.there.size));
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
        SteamAccount.prefs(c).edit().putLong("lastSync", System.currentTimeMillis()).putString("conflicts", a.toString()).remove("lastError").commit();
        return r;
    }

    @SuppressWarnings("deprecation")
    static File saves(Context c) {
        String game = c.getSharedPreferences("launcher", MODE_MULTI_PROCESS).getString("gamePath", null);
        return new File(game == null ? LauncherActivity.DEFAULT_PATH : game, "saves");
    }

    private void tell(int state, String name) {
        sendBroadcast(new Intent(STATE).setPackage(getPackageName()).putExtra("state", state).putExtra("name", name));
    }

    @Override
    public void onDestroy() {
        if (cpu.isHeld()) cpu.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
