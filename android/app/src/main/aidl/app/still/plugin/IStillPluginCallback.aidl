// Still plugins, Android runtime, contract version 1: answers to IStillPlugin.call.
package app.still.plugin;

interface IStillPluginCallback {
    /** An event while the call runs (stream: {done,size}; save: {phase,p}). */
    oneway void progress(String id, String json);
    /** The answer, JSON. Ends the call. */
    oneway void result(String id, String json);
    /** A plain message; ends the call. */
    oneway void error(String id, String message);
}
