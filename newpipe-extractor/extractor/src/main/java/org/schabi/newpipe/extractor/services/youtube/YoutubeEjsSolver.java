package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.utils.NativeJavaScript;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * yt-dlp's solver for the signature and the n parameter
 * (<a href="https://github.com/yt-dlp/ejs">yt-dlp/ejs</a>, public domain, bundled in this
 * module's resources). It reads the player with a real JavaScript parser instead of searching it
 * with patterns, so it keeps working when YouTube reshuffles the player, and yt-dlp is usually
 * first with a fix when it doesn't.
 *
 * <p>
 * Parsing a player takes seconds, so it's done once per player version ({@link #prepare}) and
 * the result kept. The prepared player is plain JavaScript with the two functions attached: run
 * with {@link #runtime}, a solve is an ordinary function call, as fast as the regular way.
 * </p>
 */
final class YoutubeEjsSolver {
    /** Takes an n parameter, gives the solved one. */
    static final String N_FUNCTION = "ttN";
    /** Takes an obfuscated signature, gives the solved one. */
    static final String SIG_FUNCTION = "ttSig";

    private static final String RESOURCES =
            "/org/schabi/newpipe/extractor/services/youtube/ejs/";
    private static final String PREPARE_FUNCTION = "ttPrepare";
    /** What yt-dlp's n function returns when it failed inside instead of throwing. */
    private static final String N_FAILED_PREFIX = "enhanced_except";

    @Nullable
    private static String solverSource;

    private YoutubeEjsSolver() {
    }

    /** It needs TestTube's native JavaScript engine; Rhino would take minutes. */
    static boolean isAvailable() {
        return NativeJavaScript.isAvailable();
    }

    /**
     * Parses {@code playerCode} and returns it with the solver's functions attached, the part to
     * keep for this player version. Slow (seconds); runs in its own JavaScript runtime, so other
     * extractions aren't held up meanwhile.
     *
     * @throws ParsingException if the solver can't make sense of the player
     */
    @Nonnull
    static String prepare(@Nonnull final String playerCode) throws ParsingException {
        try {
            final String prepared =
                    NativeJavaScript.runIsolated(solverSource(), PREPARE_FUNCTION, playerCode);
            if (prepared.isEmpty()) {
                throw new ParsingException("yt-dlp's solver returned nothing");
            }
            return prepared;
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ParsingException("Interrupted while yt-dlp's solver read the player", e);
        } catch (final IOException | RuntimeException e) {
            throw new ParsingException("yt-dlp's solver could not read the player", e);
        }
    }

    /**
     * Code that defines {@link #N_FUNCTION} and {@link #SIG_FUNCTION} from a prepared player, to
     * run like any other deobfuscation code.
     */
    @Nonnull
    static String runtime(@Nonnull final String prepared) {
        return "var _ttResult = {n: null, sig: null};\n"
                + "(function (_result) {\n" + prepared + "\n})(_ttResult);\n"
                + "function " + N_FUNCTION + "(x) {\n"
                + "  if (!_ttResult.n) throw new Error('no n function');\n"
                + "  return _ttResult.n(x);\n"
                + "}\n"
                + "function " + SIG_FUNCTION + "(x) {\n"
                + "  if (!_ttResult.sig) throw new Error('no signature function');\n"
                + "  return _ttResult.sig(x);\n"
                + "}\n";
    }

    /** Whether a solved value can be used: there, and not the n function's in-band failure. */
    static boolean isUsable(@Nullable final String solved) {
        return solved != null && !solved.isEmpty() && !solved.startsWith(N_FAILED_PREFIX);
    }

    /** The solver with what yt-dlp's own QuickJS runner adds around it. */
    @Nonnull
    private static synchronized String solverSource() throws IOException {
        if (solverSource == null) {
            solverSource = read("yt.solver.lib.min.js")
                    + "\nfunction require(name) {\n"
                    + "  const result = (lib?.lib ?? lib)[name];\n"
                    + "  if (!result) throw new Error('Missing library: ' + name);\n"
                    + "  return result;\n"
                    + "}\n"
                    + "if (typeof structuredClone !== 'function') {\n"
                    + "  var structuredClone = function (x) {"
                    + " return JSON.parse(JSON.stringify(x)); };\n"
                    + "}\n"
                    + read("yt.solver.core.min.js")
                    + "\nfunction " + PREPARE_FUNCTION + "(player) {\n"
                    + "  const output = jsc.default({type: 'player', player: player,"
                    + " output_preprocessed: true, requests: []});\n"
                    + "  if (output.type !== 'result') throw new Error(output.error);\n"
                    + "  return output.preprocessed_player;\n"
                    + "}\n";
        }
        return solverSource;
    }

    @Nonnull
    private static String read(@Nonnull final String name) throws IOException {
        try (InputStream in = YoutubeEjsSolver.class.getResourceAsStream(RESOURCES + name)) {
            if (in == null) {
                throw new IOException("Missing " + name);
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
