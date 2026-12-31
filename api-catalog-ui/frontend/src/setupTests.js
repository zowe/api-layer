/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { configure } from '@testing-library/react';

/**
 * The first load of a `React.lazy` chunk (the login page, the lazy routes of the shell, the
 * Swagger/GraphiQL views) resolves asynchronously and is compiled on the fly under jest's
 * coverage instrumentation. On a loaded CI runner that routinely takes over a second, so every
 * `findBy*`/`waitFor` that crosses a lazy boundary needs more than the 1 s Testing Library
 * default. One suite-wide async timeout keeps those waits deterministic without loosening any
 * assertion: a missing element still fails with Testing Library's own "Unable to find an
 * element by: ..." message and DOM dump, after 5 s instead of 1 s.
 *
 * `testTimeout` in jest.config.js (15 s) sits well above this value on purpose. Jest counts the
 * per-test timeout from the start of the test, so at 5 s it would kill the query with
 * "Exceeded timeout of 5000 ms for a test." and no Testing Library message or DOM evidence.
 */
configure({ asyncUtilTimeout: 5000 });
