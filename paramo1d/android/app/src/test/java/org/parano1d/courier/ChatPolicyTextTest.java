package org.parano1d.courier;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The car's chat-rules screening matches the page's (chat-safety.js): same phrases, accents and punctuation ignored. */
public class ChatPolicyTextTest {
    @Test public void knownPhrasesAreCaughtWhateverTheSpellingAround() {
        assertTrue(ChatPolicyText.breaksRules("Send nudes"));
        assertTrue(ChatPolicyText.breaksRules("ok... I WILL KILL YOU!!!"));
        assertTrue(ChatPolicyText.breaksRules("séñd   núdes"));
    }
    @Test public void ordinaryTextPasses() {
        assertFalse(ChatPolicyText.breaksRules("Running late, see you at 6"));
        assertFalse(ChatPolicyText.breaksRules("skill yourself up"));
        assertFalse(ChatPolicyText.breaksRules(""));
        assertFalse(ChatPolicyText.breaksRules(null));
    }
}
