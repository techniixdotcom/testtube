package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.utils.NativeJavaScript;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class YoutubeEjsSolver {
    static final String N_FUNCTION = "ttN";
    static final String SIG_FUNCTION = "ttSig";

    private static final String RESOURCES =
            "/org/schabi/newpipe/extractor/services/youtube/ejs/";
    private static final String PREPARE_FUNCTION = "ttPrepare";
    private static final String N_FAILED_PREFIX = "enhanced_except";

    @Nullable
    private static String solverSource;

    private YoutubeEjsSolver() {
    }

    static boolean isAvailable() {
        return NativeJavaScript.isAvailable();
    }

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

    static boolean isUsable(@Nullable final String solved) {
        return solved != null && !solved.isEmpty() && !solved.startsWith(N_FAILED_PREFIX);
    }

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
