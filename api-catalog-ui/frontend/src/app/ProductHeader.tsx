/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { useEffect, useRef, useState } from 'react';
import { Link, NavLink, useLocation, useNavigate } from 'react-router';
import PersonIcon from '@material-ui/icons/Person';
import productImage from '../assets/images/api-catalog-logo.png';
import customDoc from '../assets/images/custom-doc.png';
import { catalogPath, loginPath, overviewPath } from './routes';
import { navigateQuietly } from './navigation';
import { useSession } from '../features/auth/session';

export interface ProductHeaderProps {
    /** Configured custom documentation link as `[label, url]`. */
    docLink?: [string, string] | null;
}

const navClass = ({ isActive }: { isActive: boolean }): string =>
    isActive ? 'apiml-nav-link active' : 'apiml-nav-link';

/**
 * The single product header (brief §5 "Overview and login"): product brand to the Overview, the
 * Overview and API Catalog navigation, and one contextual account action — "Sign in" while
 * anonymous, the signed-in user with "Log out" when a session is active.
 */
export function ProductHeader({ docLink = null }: ProductHeaderProps) {
    const session = useSession();
    const location = useLocation();
    const navigate = useNavigate();
    const [menuOpen, setMenuOpen] = useState(false);
    const menuContainerRef = useRef<HTMLDivElement>(null);

    useEffect(() => {
        setMenuOpen(false);
    }, [location.pathname]);

    useEffect(() => {
        if (!menuOpen) {
            return undefined;
        }
        const handleKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape') {
                setMenuOpen(false);
            }
        };
        const handlePointerDown = (event: MouseEvent) => {
            if (menuContainerRef.current && !menuContainerRef.current.contains(event.target as Node)) {
                setMenuOpen(false);
            }
        };
        document.addEventListener('keydown', handleKeyDown);
        document.addEventListener('mousedown', handlePointerDown);
        return () => {
            document.removeEventListener('keydown', handleKeyDown);
            document.removeEventListener('mousedown', handlePointerDown);
        };
    }, [menuOpen]);

    const handleLogout = () => {
        setMenuOpen(false);
        // The session drops locally and the login page opens right away; the logout request
        // finishes in the background and never holds the signed-out state back. `logout` reports a
        // failed request itself, so nothing waits for it here.
        session.logout().catch(() => {});
        navigateQuietly(navigate, loginPath(), { replace: true });
    };

    const currentPath = `${location.pathname}${location.search}`;

    return (
        <header className="header apiml-header">
            <div className="apiml-header-bar">
                <Link to={overviewPath()} className="apiml-brand" data-testid="link">
                    <img id="logo" alt="API Catalog" src={productImage} />
                    <span id="product-title" className="apiml-product-title">
                        API Catalog
                    </span>
                </Link>
                <nav className="apiml-nav" aria-label="Primary">
                    <NavLink to={overviewPath()} end className={navClass}>
                        Overview
                    </NavLink>
                    <NavLink to={catalogPath()} className={navClass}>
                        API Catalog
                    </NavLink>
                </nav>
                <div className="right-icons apiml-header-actions">
                    {docLink !== null && (
                        <a
                            data-testid="internal-link"
                            id="internal-link"
                            rel="noopener noreferrer"
                            target="_blank"
                            className="apiml-doc-link"
                            href={docLink[1]}
                        >
                            {docLink[0]}
                            <img id="img-internal-link" alt="Internal doc" src={customDoc} />
                        </a>
                    )}
                    {session.status === 'authenticated' && (
                        <div className="logout-container apiml-account" ref={menuContainerRef}>
                            <button
                                type="button"
                                className="apiml-account-button"
                                data-testid="logout-menu"
                                aria-haspopup="true"
                                aria-expanded={menuOpen}
                                aria-controls="profile-menu"
                                aria-label={`Account menu for ${session.user ?? ''}`}
                                onClick={() => setMenuOpen((open) => !open)}
                            >
                                <PersonIcon id="profileIcon" aria-hidden="true" />
                                <span className="apiml-account-name">{session.user}</span>
                            </button>
                            {menuOpen && (
                                <div id="profile-menu" className="apiml-account-menu">
                                    <p id="user-info-text">
                                        Signed in as <strong>{session.user}</strong>
                                    </p>
                                    <ul role="menu" aria-label="Account">
                                        <li
                                            role="menuitem"
                                            tabIndex={0}
                                            id="logout-button"
                                            data-testid="logout"
                                            onClick={() => {
                                                handleLogout();
                                            }}
                                            onKeyDown={(event) => {
                                                if (event.key === 'Enter' || event.key === ' ') {
                                                    event.preventDefault();
                                                    handleLogout();
                                                }
                                            }}
                                        >
                                            Log out
                                        </li>
                                    </ul>
                                </div>
                            )}
                        </div>
                    )}
                    {session.status === 'anonymous' && (
                        <Link
                            to={loginPath()}
                            state={{ from: currentPath }}
                            className="apiml-sign-in"
                            data-testid="sign-in-link"
                        >
                            Sign in
                        </Link>
                    )}
                </div>
            </div>
        </header>
    );
}
