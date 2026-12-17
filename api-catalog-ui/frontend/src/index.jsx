/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import { Provider } from 'react-redux';
import { applyMiddleware, compose, createStore } from 'redux';
import { createEpicMiddleware } from 'redux-observable';
import { ajax } from 'rxjs/ajax';
import logger from 'redux-logger';
import * as log from 'loglevel';
import { HashRouter } from 'react-router';
import { PersistGate } from 'redux-persist/integration/react';
import { createBlacklistFilter } from 'redux-persist-transform-filter';

import reduxCatch from 'redux-catch';
import storageSession from 'redux-persist/lib/storage/session';
import { persistReducer, persistStore } from 'redux-persist';
import persistWithoutApiDocuments from './helpers/persist-without-api-docs';
import { thunk } from 'redux-thunk';
import { rootReducer } from './reducers/index';
import { rootEpic } from './epics';
import { sendError } from './actions/error-actions';
import Spinner from './components/Spinner/Spinner';
import { AsyncAppContainer } from './components/App/AsyncModules';

// Statically, unlike the rest of the styles below: these are custom properties that every other stylesheet
// reads, so they have to be in the entry bundle and in place before anything paints.
import './styles/tokens.css';

import('./index.css');

function errorHandler(error, getState, lastAction, dispatch) {
    log.error(error);
    log.debug('current state', getState());
    log.debug('last action was', lastAction);
    dispatch(sendError(`Action: ${lastAction.type} => ${error.message}`));
}

// do not save authentication errors
const authenticationReducerBlacklistFilter = createBlacklistFilter('authenticationReducer', ['error']);

const persistConfig = {
    key: 'root',
    storage: storageSession,
    blacklist: ['filtersReducer', 'loadingReducer'],
    transforms: [authenticationReducerBlacklistFilter, persistWithoutApiDocuments],
};

const epicMiddleware = createEpicMiddleware({
    dependencies: { ajax },
});

const composeEnhancers = compose;
const middlewares = [epicMiddleware, thunk, reduxCatch(errorHandler)];
if (!import.meta.env.PROD) {
    middlewares.push(logger);
}
const persistedReducer = persistReducer(persistConfig, rootReducer);
const store = createStore(persistedReducer, composeEnhancers(applyMiddleware(...middlewares)));
epicMiddleware.run(rootEpic);
const persistor = persistStore(store);

const container = document.getElementById('root');

createRoot(container).render(
    <HashRouter>
        <Provider store={store}>
            <PersistGate loading={<Spinner isLoading />} persistor={persistor}>
                <Suspense fallback={null}>
                    <AsyncAppContainer />
                </Suspense>
            </PersistGate>
        </Provider>
    </HashRouter>
);
