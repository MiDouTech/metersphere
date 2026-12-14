export const hasAnyPermission = () => !new URLSearchParams(window.location.search).has('readonly');
export default hasAnyPermission;
