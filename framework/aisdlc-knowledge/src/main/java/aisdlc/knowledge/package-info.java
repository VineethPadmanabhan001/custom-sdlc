/**
 * The knowledge base (DD-28, design section 14.4; slice 2 spec section 8.1, WP53): microskills read from several sources,
 * one catalogue over them, a plain word search, the section cutter for briefs, and the rule matcher of layer 1. It reads
 * files and runs {@code git rev-parse} only; it calls no model and opens no connection.
 *
 * <p>The entry points: {@link aisdlc.knowledge.MicroskillParser#parse}, {@link aisdlc.knowledge.KnowledgeSources#locate},
 * {@link aisdlc.knowledge.Catalogue#scan} and {@link aisdlc.knowledge.Catalogue#load}, {@link aisdlc.knowledge.KnowledgeFind#find},
 * {@link aisdlc.knowledge.SectionCutter} and {@link aisdlc.knowledge.Matcher}.
 */
package aisdlc.knowledge;
