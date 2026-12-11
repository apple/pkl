/*
 * Copyright © 2026 Apple Inc. and the Pkl project authors. All rights reserved.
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
// pkl.h
#ifndef PKL_H
#define PKL_H

#if defined(__cplusplus)
extern "C" {
#endif

#if defined(__has_extension)
#  if __has_extension(nullability)
#    define PKL_NULLABLE _Nullable
#    define PKL_NONNULL _Nonnull
#  endif
#endif

#ifndef PKL_NULLABLE
#  define PKL_NULLABLE
#  define PKL_NONNULL
#endif

#if defined(__clang__)
// suppress clang "error: type nullability specifier '_Nullable' is a Clang extension"
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wnullability-extension"
#endif

#if defined(_WIN32)
#define PKL_EXPORT __declspec(dllexport)
#else
#define PKL_EXPORT __attribute__((visibility("default")))
#endif

#define PKL_ERR_THREAD    1     /* Called using the same pexec_t but from a different thread */
#define PKL_ERR_PROTOCOL  2     /* Failed to decode a message */

/** Error details that occurred during a method call */
typedef struct {
	/**
	 * The specific message related to this error.
	 *
	 * This pointer is invalidated upon the next call into `pkl_close` or `pkl_send_message`.
	 * Its contents should be copied if it needs to stay alive longer.
	 */
	const char *PKL_NULLABLE message;
} pkl_error_t;

/**
 * Pkl executor instance that manages communication with the Pkl runtime.
 *
 * Instances should be created via `pkl_init` and destroyed via `pkl_close`.
 *
 * All calls using this executor should be synchronized in the same thread.
 */
typedef struct __pkl_exec_t pkl_exec_t;

/**
 * The callback that gets called when a message is received from Pkl.
 *
 * Messages must be deserialized to Pkl's Message Passing API:
 * https://pkl-lang.org/main/current/bindings-specification/message-passing-api.html
 *
 * @param[in] length    The length of the message bytes
 * @param[in] message   The message itself
 * @param[in] userData  User-defined data passed in from pkl_init.
 */
typedef void (*pkl_message_response_handler)(unsigned int length,
		const char *PKL_NONNULL message, void *PKL_NULLABLE userData);

/**
 * Initializes and allocates a Pkl executor, writing it to the slot pointed by `exec`.
 *
 * To clean up resources allocated by the executor, use `pkl_close()`.
 *
 * All calls using this executor should come from the same thread.
 *
 * @param[in] handler   The callback that gets called when a message is received from Pkl.
 * @param[in] userData  User-defined data that gets passed to handler.
 * @param[out] exec      The pointer to write the created pkl_exec_t to.
 * @param[out] error     The pointer to write error details to. Can optionally be `NULL`.
 *
 * @return 0 on success, non-zero on failure.
 */
PKL_EXPORT int pkl_init(pkl_message_response_handler PKL_NONNULL handler,
		void *PKL_NULLABLE userData, pkl_exec_t *PKL_NULLABLE*PKL_NONNULL exec,
		pkl_error_t *PKL_NULLABLE error);

/**
 * Send a message to Pkl, providing the length and a pointer to the first byte.
 *
 * Messages must be serialized according to Pkl's Message Passing API:
 * https://pkl-lang.org/main/current/bindings-specification/message-passing-api.html
 *
 * If a message is incorrectly serialized, returns `PKL_ERR_PROTOCOL`.
 * If called from a different thread than `pkl_exec_t`'s originating thread, returns
 * `PKL_ERR_THREAD`.
 *
 * @param[in] pexec     The Pkl executor instance.
 * @param[in] length    The length of the message, in bytes.
 * @param[in] message   The message to send to Pkl.
 * @param[out] error    The pointer to write error details to. Can optionally be `NULL`.
 *
 * @return 0 on success, and non-zero otherwise.
 */
PKL_EXPORT int pkl_send_message(const pkl_exec_t *PKL_NONNULL pexec,
		unsigned int length, const char *PKL_NONNULL message,
		pkl_error_t *PKL_NULLABLE error);

/**
 * Cleans up any resources that were created as part of the `pkl_init` process
 * for our `pkl_exec_t` instance.
 *
 * If called from a different thread than `pkl_exec_t`'s originating thread, returns
 * `PKL_ERR_THREAD`.
 *
 * @param[in] pexec     The Pkl executor instance.
 * @param[out] error    The pointer to write error details to. Can optionally be `NULL`.
 *
 * @return 0 on success, and non-zero otherwise.
 */
PKL_EXPORT int pkl_close(pkl_exec_t *PKL_NONNULL pexec,
		pkl_error_t *PKL_NULLABLE error);

/**
 * Returns a null-terminated string indicating Pkl's version.
 */
PKL_EXPORT const char* PKL_NONNULL pkl_version(void);

#if defined(__clang__)
#pragma clang diagnostic pop
#endif

#if defined(__cplusplus)
}
#endif
#endif
