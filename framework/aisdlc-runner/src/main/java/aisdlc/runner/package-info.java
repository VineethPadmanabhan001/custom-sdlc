/**
 * The stage runner (DD-19; slice 1c, sections 6, 7, 10 and 11; WP31, WP32): it carries out the step engine's answers
 * in-process, with SDK sessions for {@code agent} answers. Headless, so the UI and the evals share it. It depends on the
 * engine interface only; adapters are found at run time.
 */
package aisdlc.runner;
