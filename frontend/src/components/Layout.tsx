import { Link, NavLink, Outlet, useNavigate } from 'react-router'
import { useAuth } from '../auth'
import { Logo } from './Logo'

export function Layout() {
  const { user, signOut } = useAuth()
  const navigate = useNavigate()
  return (
    <>
      <nav className="navbar navbar-expand navbar-dark bg-dark">
        <div className="container-xl">
          <Link className="navbar-brand fw-semibold d-flex align-items-center gap-2" to="/projects">
            <Logo size={26} />
            TestPilot
          </Link>
          <ul className="navbar-nav me-auto">
            <li className="nav-item">
              <NavLink className="nav-link" to="/projects">
                Projects
              </NavLink>
            </li>
            <li className="nav-item">
              <NavLink className="nav-link" to="/settings">
                Settings
              </NavLink>
            </li>
          </ul>
          {user && (
            <div className="d-flex align-items-center gap-3">
              <span className="navbar-text text-light">
                Signed in as <strong>{user.username}</strong>
              </span>
              <button
                type="button"
                className="btn btn-outline-light btn-sm"
                onClick={async () => {
                  await signOut()
                  navigate('/login')
                }}
              >
                Sign out
              </button>
            </div>
          )}
        </div>
      </nav>
      <main className="container-xl py-4">
        <Outlet />
      </main>
    </>
  )
}
