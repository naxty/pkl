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

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.nodes.NodeInfo;
import com.oracle.truffle.api.source.SourceSection;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import org.pkl.core.SecurityManagerException;
import org.pkl.core.ast.member.SharedMemberNode;
import org.pkl.core.externalreader.ExternalReaderProcessException;
import org.pkl.core.http.HttpClientInitException;
import org.pkl.core.module.ResolvedModuleKey;
import org.pkl.core.packages.PackageLoadError;
import org.pkl.core.runtime.VmContext;
import org.pkl.core.runtime.VmLanguage;
import org.pkl.core.runtime.VmObjectBuilder;
import org.pkl.core.util.GlobResolver;
import org.pkl.core.util.GlobResolver.InvalidGlobPatternException;
import org.pkl.core.util.IoUtils;
import org.pkl.core.util.LateInit;

/**
 * AST node for dynamic glob import expressions where the import URI is computed at runtime.
 *
 * Unlike {@link ImportGlobNode} which resolves the import URI at parse time, this node evaluates
 * the expression to get the URI string at runtime.
 */
@NodeInfo(shortName = "import*")
public abstract class ImportGlobDynamicNode extends UnaryExpressionNode {
  protected final VmLanguage language;
  protected final ResolvedModuleKey currentModule;

  @Child @LateInit private SharedMemberNode memberNode;

  protected ImportGlobDynamicNode(
      VmLanguage language, SourceSection sourceSection, ResolvedModuleKey currentModule) {
    super(sourceSection);
    this.language = language;
    this.currentModule = currentModule;
  }

  private SharedMemberNode getMemberNode(URI importUri) {
    if (memberNode == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      memberNode =
          new SharedMemberNode(
              sourceSection,
              sourceSection,
              "",
              language,
              new FrameDescriptor(),
              new ImportGlobMemberBodyNode(sourceSection, language, currentModule));
    }
    return memberNode;
  }

  @Specialization
  @TruffleBoundary
  public Object doImportGlob(String globPattern) {
    if (globPattern.startsWith("...")) {
      throw exceptionBuilder().evalError("cannotGlobTripleDots").build();
    }

    var context = VmContext.get(this);

    URI parsedUri;
    try {
      parsedUri = IoUtils.toUri(globPattern);
    } catch (URISyntaxException e) {
      throw exceptionBuilder()
          .evalError("invalidModuleUri", globPattern)
          .withHint(e.getReason())
          .build();
    }

    URI resolvedUri;
    try {
      resolvedUri =
          IoUtils.resolve(context.getSecurityManager(), currentModule.getOriginal(), parsedUri);
    } catch (FileNotFoundException e) {
      throw exceptionBuilder().evalError("cannotFindModule", globPattern).build();
    } catch (URISyntaxException e) {
      throw exceptionBuilder()
          .evalError("invalidModuleUri", globPattern)
          .withHint(e.getReason())
          .build();
    } catch (IOException e) {
      throw exceptionBuilder()
          .evalError("ioErrorLoadingModule", globPattern)
          .withHint(e.getMessage())
          .build();
    } catch (PackageLoadError | SecurityManagerException | ExternalReaderProcessException e) {
      throw exceptionBuilder().withCause(e).build();
    }

    // Perform glob resolution
    try {
      var moduleKey = context.getModuleResolver().resolve(resolvedUri, this);
      if (!moduleKey.isGlobbable()) {
        throw exceptionBuilder()
            .evalError("cannotGlobUri", resolvedUri, resolvedUri.getScheme())
            .build();
      }
      var resolvedElements =
          GlobResolver.resolveGlob(
              context.getSecurityManager(),
              moduleKey,
              currentModule.getOriginal(),
              currentModule.getUri(),
              globPattern);
      var builder = new VmObjectBuilder(resolvedElements.size());
      for (var entry : resolvedElements.entrySet()) {
        builder.addEntry(entry.getKey(), getMemberNode(resolvedUri));
      }
      return builder.toMapping(resolvedElements);
    } catch (IOException e) {
      throw exceptionBuilder().evalError("ioErrorResolvingGlob", resolvedUri).withCause(e).build();
    } catch (SecurityManagerException | HttpClientInitException e) {
      throw exceptionBuilder().withCause(e).build();
    } catch (PackageLoadError e) {
      throw exceptionBuilder().adhocEvalError(e.getMessage()).build();
    } catch (InvalidGlobPatternException e) {
      throw exceptionBuilder()
          .evalError("invalidGlobPattern", globPattern)
          .withHint(e.getMessage())
          .build();
    } catch (ExternalReaderProcessException e) {
      throw exceptionBuilder().evalError("externalReaderFailure").withCause(e).build();
    }
  }
}
