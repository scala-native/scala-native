package scala.scalanative.javalibintf.testkit;

/**
 * Changes environment variables seen by {@link java.lang.System#getenv()}, for tests of code
 * that reads its configuration from the environment.
 *
 * <p>As on the JVM, {@code System.getenv} shows the environment as it was when it was first
 * called: later changes made with the C library {@code setenv} or {@code unsetenv} do not
 * reach it. The methods of this class change both the values returned by
 * {@code System.getenv} and the process environment, seen by native code and by child
 * processes. On Windows the process environment is changed with
 * {@code SetEnvironmentVariableW}: the C runtime's own copy, read by its {@code getenv},
 * keeps the old values.
 *
 * <p>Changes are not synchronized with code iterating over the map returned by
 * {@link java.lang.System#getenv()} in another thread.
 */
public final class System {
  private System() {}

  /**
   * Sets an environment variable, adding it if it does not exist.
   *
   * <p>On Windows names ignore case: the variable replaces any variable whose name differs
   * only in case.
   *
   * @param name the name of the variable
   * @param value the new value of the variable
   * @throws NullPointerException if {@code name} or {@code value} is null
   * @throws IllegalArgumentException if {@code name} is empty or contains {@code '='} (on
   *     Windows, after its first character) or {@code '\0'}, or if {@code value} contains {@code '\0'}, or if either contains an
   *     unpaired surrogate
   * @throws IllegalStateException if the process environment could not be changed
   */
  public static final void setEnv(java.lang.String name, java.lang.String value) {
    throw new AssertionError("stub");
  }

  /**
   * Removes an environment variable. Does nothing if it does not exist.
   *
   * @param name the name of the variable
   * @throws NullPointerException if {@code name} is null
   * @throws IllegalArgumentException if {@code name} is empty or contains {@code '='} (on
   *     Windows, after its first character) or {@code '\0'} or an unpaired surrogate
   * @throws IllegalStateException if the process environment could not be changed
   */
  public static final void unsetEnv(java.lang.String name) {
    throw new AssertionError("stub");
  }
}
