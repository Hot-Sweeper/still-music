// Whether the account the home keeps for a source still works, asked of its service.
// Still Music ships without an account service (app/account-service.js), so nobody can tell.

/** { account, premium } for the account in `text` (a cookies.txt), or null when nobody can tell. */
export const askService = () => null;
/** What a source says when the sign-in it was given stopped working: nothing here matches. */
export const ROTATED = /(?!)/;
