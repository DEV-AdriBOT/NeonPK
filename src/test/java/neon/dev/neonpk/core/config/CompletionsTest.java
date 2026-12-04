package neon.dev.neonpk.core.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompletionsTest {

	private static final List<String> ROUTES = List.of("tower", "iceline");

	/** What the game does: completes the word the caret is in, so that is what is tested. */
	private static List<String> at(String text) {
		return Completions.forInput(text, text.length(), ROUTES);
	}

	@Test
	@DisplayName("the prefix alone offers the command group")
	void prefixOffersGroup() {
		assertEquals(List.of("%pk"), at("%"));
		assertEquals(List.of("%pk"), at("%p"));
	}

	@Test
	@DisplayName("a line that is not ours gets nothing")
	void otherLinesAreLeftAlone() {
		assertTrue(at("hello").isEmpty());
		assertTrue(at("/give").isEmpty());
		assertTrue(at("%other sub").isEmpty(), "only %pk is ours");
	}

	@Test
	@DisplayName("after the group it offers subcommands, whether or not a space was typed")
	void subcommands() {
		assertTrue(at("%pk ").contains("start"));
		assertTrue(at("%pk ").contains("verify"));
		// Still the subcommand slot while the word is being typed; the game filters by prefix.
		assertTrue(at("%pk st").contains("start"));
		assertTrue(at("%pk st").contains("status"));
		assertTrue(at("%pk st").contains("stop"));
	}

	@Test
	@DisplayName("set offers flag names, then the values that parse")
	void setOffersFlagsThenValues() {
		List<String> flags = at("%pk set ");
		assertTrue(flags.contains("no-fall"));
		assertTrue(flags.contains("tol"));

		assertEquals(List.of("true", "false"), at("%pk set no-fall "),
			"a boolean flag takes true or false");
		assertTrue(at("%pk set tol ").isEmpty(),
			"a numeric flag has no sensible fixed values to offer");
	}

	@Test
	@DisplayName("load offers saved routes, run offers routes and flags")
	void routeNames() {
		assertEquals(ROUTES, at("%pk load "));

		List<String> run = at("%pk run ");
		assertTrue(run.contains("tower"));
		assertTrue(run.contains("--speed"), "run also takes flags");
	}

	@Test
	@DisplayName("save offers nothing, because the name is being invented")
	void saveOffersNothing() {
		assertTrue(at("%pk save ").isEmpty());
	}

	@Test
	@DisplayName("train offers its own words plus flags")
	void trainWords() {
		List<String> train = at("%pk train ");
		assertTrue(train.contains("stop"));
		assertTrue(train.contains("report"));
		assertTrue(train.contains("--safe"));
	}

	@Test
	@DisplayName("anywhere else it offers flags, negated where that means something")
	void flagsEverywhereElse() {
		List<String> flags = at("%pk start ");
		assertTrue(flags.contains("--no-fall"));
		assertTrue(flags.contains("--sprint"));
		assertTrue(flags.contains("--no-sprint"), "boolean flags can be turned off");
		assertFalse(flags.contains("--no-no-fall"),
			"--no-fall is its own flag, negating it would be nonsense");
	}

	@Test
	@DisplayName("every declared flag is offered, so adding one needs no extra work")
	void everyFlagIsOffered() {
		List<String> flags = Completions.flagWords();
		for (String name : Flags.SPECS.keySet()) {
			assertTrue(flags.contains("--" + name), "missing completion for --" + name);
		}
	}

	@Test
	@DisplayName("the caret, not the end of the line, decides which word is completed")
	void caretPosition() {
		String line = "%pk set no-fall true";
		// Caret right after "set ": still choosing a flag, even though a value follows.
		List<String> atFlag = Completions.forInput(line, "%pk set ".length(), ROUTES);
		assertTrue(atFlag.contains("no-fall"));
		assertFalse(atFlag.contains("true"));
	}
}
