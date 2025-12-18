/*
 * Copyright © 2024-2025 Apple Inc. and the Pkl project authors. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.pkl.core.ast.expression.unary;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.NodeInfo;
import com.oracle.truffle.api.source.SourceSection;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import org.pkl.core.SecurityManagerException;
import org.pkl.core.externalreader.ExternalReaderProcessException;
import org.pkl.core.http.HttpClientInitException;
import org.pkl.core.module.ResolvedModuleKey;
import org.pkl.core.packages.PackageLoadError;
import org.pkl.core.runtime.VmContext;
import org.pkl.core.runtime.VmLanguage;
import org.pkl.core.util.IoUtils;

/**
 * AST node for dynamic import expressions where the import URI is computed at runtime.
 *
 * Unlike {@link ImportNode} which resolves the import URI at parse time, this node evaluates the
 * expression to get the URI string at runtime.
 */
@NodeInfo(shortName = "import")
public abstract class ImportDynamicNode extends UnaryExpressionNode {
  protected final VmLanguage language;
  protected final ResolvedModuleKey currentModule;

  protected ImportDynamicNode(
      VmLanguage language, SourceSection sourceSection, ResolvedModuleKey currentModule) {
    super(sourceSection);
    this.language = language;
    this.currentModule = currentModule;
  }

  @Specialization
  @TruffleBoundary
  public Object doImport(String importUri) {
    var context = VmContext.get(this);

    URI parsedUri;
    try {
      parsedUri = IoUtils.toUri(importUri);
    } catch (URISyntaxException e) {
      throw exceptionBuilder()
          .evalError("invalidModuleUri", importUri)
          .withHint(e.getReason())
          .build();
    }

    URI resolvedUri;
    try {
      resolvedUri =
          IoUtils.resolve(context.getSecurityManager(), currentModule.getOriginal(), parsedUri);
    } catch (FileNotFoundException e) {
      throw exceptionBuilder().evalError("cannotFindModule", importUri).build();
    } catch (URISyntaxException e) {
      throw exceptionBuilder()
          .evalError("invalidModuleUri", importUri)
          .withHint(e.getReason())
          .build();
    } catch (IOException e) {
      throw exceptionBuilder()
          .evalError("ioErrorLoadingModule", importUri)
          .withHint(e.getMessage())
          .build();
    } catch (PackageLoadError | SecurityManagerException | ExternalReaderProcessException e) {
      throw exceptionBuilder().withCause(e).build();
    }

    if (!resolvedUri.isAbsolute()) {
      throw exceptionBuilder()
          .evalError("cannotHaveRelativeImport", currentModule.getUri())
          .build();
    }

    try {
      context.getSecurityManager().checkImportModule(currentModule.getUri(), resolvedUri);
      var moduleToImport = context.getModuleResolver().resolve(resolvedUri, this);
      return language.loadModule(moduleToImport, this);
    } catch (SecurityManagerException | PackageLoadError | HttpClientInitException e) {
      throw exceptionBuilder().withCause(e).build();
    }
  }
}
