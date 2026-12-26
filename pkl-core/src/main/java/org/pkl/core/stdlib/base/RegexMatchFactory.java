/*
 * Copyright © 2024-2026 Apple Inc. and the Pkl project authors. All rights reserved.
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
package org.pkl.core.stdlib.base;

import java.util.regex.MatchResult;
import org.pkl.core.runtime.BaseModule;
import org.pkl.core.runtime.VmList;
import org.pkl.core.runtime.VmNull;
import org.pkl.core.runtime.VmTyped;
import org.pkl.core.stdlib.VmObjectFactory;

final class RegexMatchFactory {
  private RegexMatchFactory() {}

  // A full match (-1) has the same bounds as group 0, but only the full match has groups.
  private record Match(String input, MatchResult result, int groupIndex) {
    int index() {
      return groupIndex == -1 ? 0 : groupIndex;
    }
  }

  static VmTyped create(String input, MatchResult result) {
    return factory.create(new Match(input, result, -1));
  }

  private static final VmObjectFactory<Match> factory =
      new VmObjectFactory<>(BaseModule::getRegexMatchClass);

  static {
    factory
        .addStringProperty("value", match -> match.result.group(match.index()))
        .addIntProperty(
            "start", match -> match.input.codePointCount(0, match.result.start(match.index())))
        .addIntProperty(
            "end", match -> match.input.codePointCount(0, match.result.end(match.index())))
        .addListProperty(
            "groups",
            match -> {
              if (match.groupIndex != -1) {
                // a group match has no groups of its own
                return VmList.EMPTY;
              }
              var result = match.result;
              var builder = VmList.EMPTY.builder();
              for (var i = 0; i <= result.groupCount(); i++) {
                if (result.start(i) == -1) {
                  // group produced no match
                  builder.add(VmNull.withoutDefault());
                } else {
                  builder.add(factory.create(new Match(match.input, result, i)));
                }
              }
              return builder.build();
            });
  }
}
