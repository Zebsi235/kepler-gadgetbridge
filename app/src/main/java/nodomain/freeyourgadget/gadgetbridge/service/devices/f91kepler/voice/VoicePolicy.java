package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** No Android or transport dependencies. Only a final, locally validated plan can reach an executor. */
final class VoicePolicy {
    enum Action {
        RING("Ring phone"), STOP("Stop ringing"), PLAY("Play music"), PAUSE("Pause music"),
        NEXT("Next track"), BATTERY("Phone battery"), WEATHER("Cached weather"),
        TORCH("Flashlight on for 30 seconds"), DARK("Flashlight off"), VOLUME("Media volume"),
        TIMER("Timer"), NOTE("Note"), TODO("To-do"), SMS("Send SMS"), ANSWER("Answer");

        final String label;
        Action(String label) { this.label = label; }
        boolean basic() { return ordinal() <= BATTERY.ordinal(); }
        boolean fixed() { return ordinal() < VOLUME.ordinal(); }
    }

    record Plan(Action action, String argument, String recipient) {
        Plan(Action action) { this(action, "", ""); }
        String describe() {
            return action.label + (recipient.isEmpty() ? "" : " → " + recipient)
                    + (argument.isEmpty() ? "" : " · " + argument);
        }
    }

    record Outcome(int status, String message) {
        static Outcome blocked(String reason) { return new Outcome(5, reason); }
    }

    static final class Blocked extends IllegalArgumentException {
        Blocked(String reason) { super(reason); }
    }

    interface Executor {
        void preflight(Plan plan);
        boolean valid();
        boolean locked();
        Outcome perform(Plan plan);
    }

    private static final Pattern NEGATIVE = Pattern.compile(
            "(?iu)\\b(no|not|never|cancel|don['’]?t|do not|stop sending|nicht|kein[e]?|niemals|abbrechen)\\b");
    private static final Pattern SEND = Pattern.compile(
            "(?iu)^(?:text|message|send (?:a )?(?:message|text|sms) to) ([\\p{L}]+) (?:saying )?(.+)$");
    private static final Pattern RESERVED = Pattern.compile(
            "(?iu)\\b(say|saying|send|text|sms|message|tell|call|dial|quote|ignore|schreib|sende|ruf)\\b");
    private static final Pattern TIMER = Pattern.compile("^(?:set (?:a )?timer (?:for )?|timer )(.+) (seconds?|minutes?)$");
    private static final Map<String, Action> EN = new LinkedHashMap<>(), DE = new LinkedHashMap<>();

    static {
        add(EN, Action.RING, "where is my phone", "ring my phone", "find my phone");
        add(EN, Action.STOP, "stop ringing", "stop ringing my phone");
        add(EN, Action.PLAY, "play music", "resume music", "resume playback");
        add(EN, Action.PAUSE, "pause music", "pause", "pause playback");
        add(EN, Action.NEXT, "next song", "next track", "skip song");
        add(EN, Action.BATTERY, "battery", "phone battery", "check battery", "battery level", "check my battery");
        add(EN, Action.WEATHER, "weather", "weather today");
        add(EN, Action.TORCH, "flashlight on", "turn on the flashlight");
        add(EN, Action.DARK, "flashlight off", "turn off the flashlight");
        add(DE, Action.RING, "wo ist mein handy", "finde mein handy");
        add(DE, Action.STOP, "klingeln stoppen");
        add(DE, Action.PLAY, "spiel musik", "musik abspielen");
        add(DE, Action.PAUSE, "musik pausieren", "pause");
        add(DE, Action.NEXT, "nächstes lied");
        add(DE, Action.BATTERY, "akku", "akkustand");
        add(DE, Action.WEATHER, "wetter", "wetter heute");
        add(DE, Action.TORCH, "taschenlampe an");
        add(DE, Action.DARK, "taschenlampe aus");
    }

    private static void add(Map<String, Action> map, Action a, String... words) {
        for (String phrase : words) map.put(phrase, a);
    }

    /** Restrict decoding only where free text cannot be used. Keep explicit
     * negatives and the unknown token so noise is never forced into a command. */
    static List<String> vocabulary(boolean german, boolean locked, boolean offline,
                                   EnumSet<Action> allowed, Map<String, Action> custom) {
        if (german || !custom.isEmpty() || (!locked && (!offline || allowed.stream().anyMatch(a -> !a.basic()))))
            return List.of();
        List<String> grammar = new ArrayList<>();
        EN.forEach((phrase,action) -> { if (action.basic()) grammar.add(phrase); });
        grammar.addAll(List.of("do not", "don't", "never", "no", "cancel", "send a message",
                "text", "tell", "call", "stop", "[unk]"));
        return grammar;
    }

    static String key(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("(?U)\\s+", " ").trim().replaceAll("^[.!?, ]+|[.!?, ]+$", "");
    }

    private static int number(String value, int max) {
        String[] small = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ");
        String[] tens = "- - twenty thirty forty fifty sixty seventy eighty ninety".split(" ");
        int n = -1;
        if (value.matches("[0-9]{1,5}")) n = Integer.parseInt(value);
        for (int i = 0; i < small.length; i++) if (small[i].equals(value)) n = i;
        for (int i = 2; i < tens.length; i++) {
            if (tens[i].equals(value)) n = i * 10;
            for (int j = 1; j <= 9; j++) if ((tens[i] + " " + small[j]).equals(value)) n = i * 10 + j;
        }
        if ("one hundred".equals(value)) n = 100;
        if (n < 0 || n > max) throw new Blocked("Check the number");
        return n;
    }

    static void validateAlias(String words, boolean german) {
        String k = key(words);
        if (!k.matches("[\\p{L} ]{2,60}") || (german ? DE : EN).containsKey(k)
                || RESERVED.matcher(k).find() || NEGATIVE.matcher(k).find()
                || k.matches(".*\\b(timer|volume|note|add|and|und)\\b.*")) throw new Blocked("Choose a distinct phrase");
    }

    // A null plan is the only result eligible for online interpretation.
    static List<Plan> match(String raw, double confidence, boolean german, Map<String, Action> custom,
                            Map<String, String> contacts) {
        String k = key(raw);
        if (!(confidence >= .85 && confidence <= 1) || k.contains("[unk]") || k.isEmpty() || raw.length() > 400
                || raw.matches("(?s).*[“”\"«»\\p{Cntrl}].*") || NEGATIVE.matcher(k).find())
            throw new Blocked("Unclear or cancelled");
        Action a = (german ? DE : EN).get(k);
        if (a == null) a = custom.get(k);
        if (a != null && a.fixed()) return List.of(new Plan(a));
        if (!german) {
            List<Plan> plans = new ArrayList<>();
            String command = raw.replaceFirst("(?i)^pause(?: music)? and ", "");
            if (!command.equals(raw)) plans.add(new Plan(Action.PAUSE));
            Matcher m = SEND.matcher(command);
            if (m.matches()) {
                String alias = key(m.group(1)), body = m.group(2);
                if (confidence < .95 || !contacts.containsKey(alias) || body.isBlank() || body.length() > 320
                        || RESERVED.matcher(body).find() || body.matches("(?i)^(and|or|also|plus|to|saying)( .*)?$")
                        || contacts.containsKey(key(body.split(" ",2)[0])))
                    throw new Blocked("Check recipient or message");
                plans.add(new Plan(Action.SMS, body, alias));
                return plans;
            }
            if (!plans.isEmpty()) throw new Blocked("Incomplete command");
            Matcher timer = TIMER.matcher(k);
            if (timer.matches()) {
                int seconds = number(timer.group(1),86400) * (timer.group(2).startsWith("m") ? 60 : 1);
                if (seconds < 1 || seconds > 86400) throw new Blocked("Check timer duration");
                return List.of(new Plan(Action.TIMER, Integer.toString(seconds), ""));
            }
            if (k.startsWith("volume ")) return List.of(new Plan(Action.VOLUME,
                    Integer.toString(number(k.substring(7).replaceFirst(" percent$", ""), 100)), ""));
            for (String prefix : new String[]{"note ", "add to do ", "add to my list "}) {
                if (raw.regionMatches(true,0,prefix,0,prefix.length())) {
                    String body = raw.substring(prefix.length());
                    boolean note = prefix.equals("note ");
                    if (body.isBlank() || body.length() > (note ? 240 : 120)) throw new Blocked("Check text");
                    return List.of(new Plan(note ? Action.NOTE : Action.TODO,body,""));
                }
            }
        }
        if (RESERVED.matcher(k).find() || k.matches(".*\\b(and|und|timer|volume|note|add)\\b.*") || k.length() > 240)
            throw new Blocked("No safe match");
        return null;
    }

    static Outcome dispatch(List<Plan> plans, EnumSet<Action> allowed, boolean trial, Executor executor) {
        if (plans == null || plans.isEmpty() || plans.size() > 2 || (plans.size() == 2 &&
                (plans.get(0).action != Action.PAUSE || plans.get(1).action != Action.SMS)))
            throw new Blocked("No phrase");
        for (Plan p : plans) {
            if (!allowed.contains(p.action)) throw new Blocked("Action disabled");
            check(p,executor);
            executor.preflight(p);
        }
        if (trial) return new Outcome(4, "Would " + describe(plans) + ". Nothing ran.");
        Outcome result = null;
        for (Plan p : plans) {
            try {
                check(p,executor);
                executor.preflight(p);
                check(p,executor);
                Outcome next = executor.perform(p);
                result = result == null ? next : new Outcome(next.status, result.message + ". " + next.message);
                if (next.status > 1) break;
            } catch (Blocked blocked) {
                if (result == null) throw blocked;
                return new Outcome(5, result.message + ". " + blocked.getMessage());
            } catch (RuntimeException uncertain) {
                return new Outcome(3, (result == null ? "" : result.message + ". ") + "Outcome unknown");
            }
        }
        return result;
    }

    private static void check(Plan p, Executor e) {
        if (!e.valid()) throw new Blocked("Cancelled");
        if (!p.action.basic() && e.locked()) throw new Blocked("Locked");
    }

    static String describe(List<Plan> plans) {
        return plans.get(0).describe() + (plans.size() == 2 ? " then " + plans.get(1).describe() : "");
    }
}
