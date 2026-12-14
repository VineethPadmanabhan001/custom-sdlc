/**
 * The internal dependency map (DD-29; slice 2 spec section 9, WP60): Maven's resolved graph under
 * {@code deps.internalGroups}, the parent chains and imported BOMs, and the API of each internal library (its sources
 * jar unpacked, or the signatures {@code javap} lists from the binary jar) in the derived cache
 * {@code <user home>\cache\deps\}. All traffic is Maven's, through the repo's wrapper; this module opens no connection
 * and calls no model.
 *
 * <p>The entry points: {@link aisdlc.deps.DepsMap#forRepo} and {@link aisdlc.deps.DepsMap#build} (the engine's
 * mechanical step), {@link aisdlc.deps.DepsMap#read} (the stored map), {@link aisdlc.deps.DepsMap#pomSha256} (is it
 * stale?), {@link aisdlc.deps.DepsFind#find}; {@link aisdlc.deps.Maven} and {@link aisdlc.deps.DependencyTree} for
 * {@code doctor --probe} check 19. The commands are in {@link aisdlc.deps.cli.DepsCommand}.
 */
package aisdlc.deps;
