/* eslint-disable import/prefer-default-export -- fixture must expose the production named API */
// Fixture IAM only; production RBAC is verified separately, never inferred from this browser harness.
export const hasAnyPermission = () => true;
