import { Navigate, useSearchParams } from 'react-router-dom';

/** Opens invite links in their older form, /invite?token=…, which may still be in people's mail. */
export default function InviteLinkRedirect() {
  const [searchParams] = useSearchParams();
  const token = searchParams.get('token');
  return <Navigate to={token ? `/invite/${encodeURIComponent(token)}` : '/login'} replace />;
}
