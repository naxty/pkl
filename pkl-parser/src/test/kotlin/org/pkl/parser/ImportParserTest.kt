/*
 * Copyright © 2025 Apple Inc. and the Pkl project authors. All rights reserved.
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
package org.pkl.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.pkl.parser.syntax.Expr
import org.pkl.parser.syntax.ImportClause

/**
 * Tests for import statement parsing behavior.
 *
 * Import expressions in Pkl now support both:
 * - Static imports: string literals that can be resolved at parse time
 * - Dynamic imports: expressions that are evaluated at runtime
 *
 * Top-level import declarations still require string constants for static analysis.
 *
 * Key implementation locations:
 * - Parser.parseImportDecl() - parses top-level import declarations (string constant only)
 * - Parser.parseExprAtom() - parses import(...) and import*(...) expressions (any expression)
 */
class ImportParserTest {

  private val parser = Parser()

  // ==================== Valid Import Declarations ====================

  @Test
  fun `parse simple import declaration`() {
    val module = parser.parseModule("import \"foo.pkl\"")
    val imports = module.getImports()
    assertThat(imports).hasSize(1)
    assertThat(imports[0].getImportStr().getString()).isEqualTo("foo.pkl")
    assertThat(imports[0].isGlob()).isFalse()
  }

  @Test
  fun `parse import declaration with alias`() {
    val module = parser.parseModule("import \"foo.pkl\" as bar")
    val imports = module.getImports()
    assertThat(imports).hasSize(1)
    assertThat(imports[0].getImportStr().getString()).isEqualTo("foo.pkl")
    assertThat(imports[0].getAlias()?.getValue()).isEqualTo("bar")
  }

  @Test
  fun `parse glob import declaration`() {
    val module = parser.parseModule("import* \"*.pkl\"")
    val imports = module.getImports()
    assertThat(imports).hasSize(1)
    assertThat(imports[0].getImportStr().getString()).isEqualTo("*.pkl")
    assertThat(imports[0].isGlob()).isTrue()
  }

  @Test
  fun `parse multiple import declarations`() {
    val module =
      parser.parseModule(
        """
      import "foo.pkl"
      import "bar.pkl" as baz
      import* "lib/*.pkl"
      """
          .trimIndent()
      )
    val imports = module.getImports()
    assertThat(imports).hasSize(3)
    assertThat(imports.map { it.getImportStr().getString() })
      .containsExactly("foo.pkl", "bar.pkl", "lib/*.pkl")
  }

  @Test
  fun `parse import with path`() {
    val module = parser.parseModule("import \"path/to/module.pkl\"")
    assertThat(module.getImports()[0].getImportStr().getString()).isEqualTo("path/to/module.pkl")
  }

  @Test
  fun `parse import with package uri`() {
    val module = parser.parseModule("import \"package://example.com/pkg@1.0.0#/Module.pkl\"")
    assertThat(module.getImports()[0].getImportStr().getString())
      .isEqualTo("package://example.com/pkg@1.0.0#/Module.pkl")
  }

  // ==================== Valid Import Expressions (Static) ====================

  @Test
  fun `parse import expression with string literal`() {
    val expr = parser.parseExpressionInput("import(\"foo.pkl\")")
    assertThat(expr).isInstanceOf(Expr.ImportExpr::class.java)
    val importExpr = expr as Expr.ImportExpr
    assertThat(importExpr.getImportStrIfConstant()?.getString()).isEqualTo("foo.pkl")
    assertThat(importExpr.isGlob()).isFalse()
  }

  @Test
  fun `parse glob import expression with string literal`() {
    val expr = parser.parseExpressionInput("import*(\"*.pkl\")")
    assertThat(expr).isInstanceOf(Expr.ImportExpr::class.java)
    val importExpr = expr as Expr.ImportExpr
    assertThat(importExpr.getImportStrIfConstant()?.getString()).isEqualTo("*.pkl")
    assertThat(importExpr.isGlob()).isTrue()
  }

  @Test
  fun `parse import expression in property`() {
    val module =
      parser.parseModule(
        """
      myModule = import("other.pkl")
      """
          .trimIndent()
      )
    assertThat(module.getProperties()).hasSize(1)
  }

  // ==================== Valid Import Expressions (Dynamic) ====================

  @Test
  fun `parse import expression with variable`() {
    // Dynamic import with variable - now allowed!
    val expr = parser.parseExpressionInput("import(myPath)")
    assertThat(expr).isInstanceOf(Expr.ImportExpr::class.java)
    val importExpr = expr as Expr.ImportExpr
    // getImportStrIfConstant returns null for non-constant expressions
    assertThat(importExpr.getImportStrIfConstant()).isNull()
    // getImportExpr returns the actual expression
    assertThat(importExpr.getImportExpr()).isInstanceOf(Expr.UnqualifiedAccessExpr::class.java)
  }

  @Test
  fun `parse import expression with function call`() {
    val expr = parser.parseExpressionInput("""import(getPath())""")
    assertThat(expr).isInstanceOf(Expr.ImportExpr::class.java)
    val importExpr = expr as Expr.ImportExpr
    assertThat(importExpr.getImportStrIfConstant()).isNull()
    assertThat(importExpr.getImportExpr()).isInstanceOf(Expr.UnqualifiedAccessExpr::class.java)
  }

  @Test
  fun `parse import expression with binary expression`() {
    val expr = parser.parseExpressionInput("""import("base" + "/foo.pkl")""")
    assertThat(expr).isInstanceOf(Expr.ImportExpr::class.java)
    val importExpr = expr as Expr.ImportExpr
    assertThat(importExpr.getImportStrIfConstant()).isNull()
    assertThat(importExpr.getImportExpr()).isInstanceOf(Expr.BinaryOperatorExpr::class.java)
  }

  @Test
  fun `parse import expression with interpolated string`() {
    val expr = parser.parseExpressionInput("""import("\(path)/foo.pkl")""")
    assertThat(expr).isInstanceOf(Expr.ImportExpr::class.java)
    val importExpr = expr as Expr.ImportExpr
    // Interpolated strings are not constant
    assertThat(importExpr.getImportStrIfConstant()).isNull()
    assertThat(importExpr.getImportExpr())
      .isInstanceOf(Expr.SingleLineStringLiteralExpr::class.java)
  }

  @Test
  fun `parse glob import expression with variable`() {
    val expr = parser.parseExpressionInput("""import*(globPattern)""")
    assertThat(expr).isInstanceOf(Expr.ImportExpr::class.java)
    val importExpr = expr as Expr.ImportExpr
    assertThat(importExpr.isGlob()).isTrue()
    assertThat(importExpr.getImportStrIfConstant()).isNull()
    assertThat(importExpr.getImportExpr()).isInstanceOf(Expr.UnqualifiedAccessExpr::class.java)
  }

  @Test
  fun `parse import expression with conditional`() {
    val expr =
      parser.parseExpressionInput("""import(if (useLocal) "local.pkl" else "remote.pkl")""")
    assertThat(expr).isInstanceOf(Expr.ImportExpr::class.java)
    val importExpr = expr as Expr.ImportExpr
    assertThat(importExpr.getImportStrIfConstant()).isNull()
    assertThat(importExpr.getImportExpr()).isInstanceOf(Expr.IfExpr::class.java)
  }

  // ==================== Import Declarations Still Require String Constant ====================

  @Test
  fun `import declaration rejects interpolation`() {
    // Import declarations require string constants, not interpolated strings.
    // This ensures top-level imports are statically analyzable.
    val error = assertThrows<ParserError> { parser.parseModule("import \"\\(path)/foo.pkl\"") }
    assertThat(error.message).contains("cannot have interpolated values")
  }

  @Test
  fun `glob import declaration rejects interpolation`() {
    val error = assertThrows<ParserError> { parser.parseModule("import* \"\\(path)/*.pkl\"") }
    assertThat(error.message).contains("cannot have interpolated values")
  }

  @Test
  fun `import declaration rejects variable reference`() {
    // Variables cannot be used in import declarations (top-level).
    // The parser expects a string literal, not an identifier.
    val error = assertThrows<ParserError> { parser.parseModule("import myPath") }
    // Expects a string but gets identifier
    assertThat(error.message).containsAnyOf("unexpectedToken", "\"")
  }


  // ==================== Error Cases ====================

  @Test
  fun `import declaration requires string after keyword`() {
    val error = assertThrows<ParserError> { parser.parseModule("""import""") }
    assertThat(error).isNotNull()
  }

  @Test
  fun `import expression requires opening paren`() {
    val error = assertThrows<ParserError> { parser.parseExpressionInput("import \"foo.pkl\"") }
    assertThat(error.message).containsAnyOf("unexpectedToken", "(")
  }

  @Test
  fun `import expression requires closing paren`() {
    val error = assertThrows<ParserError> { parser.parseExpressionInput("import(\"foo.pkl\"") }
    assertThat(error.message).containsAnyOf("unexpectedToken", ")", "missingDelimiter")
  }

  // ==================== Static Analysis Support ====================

  /**
   * Tests the getImportStrIfConstant() method for static analysis.
   *
   * Static imports (string literals) return a StringConstant. Dynamic imports (variables,
   * expressions) return null.
   */
  @Test
  fun `getImportStrIfConstant distinguishes static vs dynamic imports`() {
    // Static import - constant string
    val staticExpr = parser.parseExpressionInput("import(\"static.pkl\")") as Expr.ImportExpr
    assertThat(staticExpr.getImportStrIfConstant()).isNotNull()
    assertThat(staticExpr.getImportStrIfConstant()?.getString()).isEqualTo("static.pkl")

    // Dynamic import - variable
    val dynamicExpr = parser.parseExpressionInput("import(myVar)") as Expr.ImportExpr
    assertThat(dynamicExpr.getImportStrIfConstant()).isNull()

    // Dynamic import - interpolated string
    val interpolatedExpr = parser.parseExpressionInput("import(\"\\(x).pkl\")") as Expr.ImportExpr
    assertThat(interpolatedExpr.getImportStrIfConstant()).isNull()

    // Dynamic import - concatenation
    val concatExpr = parser.parseExpressionInput("import(\"a\" + \"b\")") as Expr.ImportExpr
    assertThat(concatExpr.getImportStrIfConstant()).isNull()
  }

  // ==================== Design Documentation ====================

  /**
   * This test documents the import system design.
   *
   * Import declarations (top-level) require string constants for:
   * 1. **Static Analysis**: Build tools need to determine module dependencies statically.
   * 2. **IDE Support**: IDEs can provide navigation and refactoring.
   *
   * Import expressions now support dynamic values:
   * - `import("literal.pkl")` - static, analyzable at parse time
   * - `import(variable)` - dynamic, resolved at runtime
   * - `import("\(path)/file.pkl")` - dynamic, resolved at runtime
   *
   * Use `getImportStrIfConstant()` for static analysis tools. Use `getImportExpr()` to get the
   * expression for runtime evaluation.
   */
  @Test
  fun `design documentation - static vs dynamic imports`() {
    val module =
      parser.parseModule(
        """
      import "static/path.pkl"

      staticResult = import("another/static.pkl")
      dynamicResult = import(computedPath)
      """
          .trimIndent()
      )

    // Top-level import declaration - always static
    val importClause = module.getImports()[0]
    assertThat(importClause).isInstanceOf(ImportClause::class.java)
    assertThat(importClause.getImportStr().getString()).isEqualTo("static/path.pkl")

    // Static import expression - can be analyzed
    val properties = module.getProperties()
    val staticImport = properties[0].getExpr() as Expr.ImportExpr
    assertThat(staticImport.getImportStrIfConstant()?.getString()).isEqualTo("another/static.pkl")

    // Dynamic import expression - cannot be statically analyzed
    val dynamicImport = properties[1].getExpr() as Expr.ImportExpr
    assertThat(dynamicImport.getImportStrIfConstant()).isNull()
    assertThat(dynamicImport.getImportExpr()).isInstanceOf(Expr.UnqualifiedAccessExpr::class.java)
  }
}
