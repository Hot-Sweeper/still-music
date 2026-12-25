// Still plugins, Android runtime, contract version 1 (still-ecosystem/plugins/SPEC.md).
// A plugin APK exports a service for the action app.still.plugin.MUSIC_SOURCE that
// returns this binder. Payloads are the same JSON as the home runtime's calls.
package app.still.plugin;

import app.still.plugin.IStillPluginCallback;

interface IStillPlugin {
    /** JSON {"contract":1,"manifest":{...still-plugin.json...}} */
    String hello();
    /** Starts a call; the answer comes to cb with the same id. */
    oneway void call(String id, String method, String json, IStillPluginCallback cb);
    /** The app no longer waits for this call. */
    oneway void cancel(String id);
}
