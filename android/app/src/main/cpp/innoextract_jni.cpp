/*
 * JNI bridge between the Android app and innoextract.
 *
 * Replaces src/cli/main.cpp: builds an extract_options from the arguments passed in from
 * Kotlin, runs process_file() and forwards everything innoextract prints (stdout/stderr) as
 * individual lines, plus progress updates, to a Kotlin callback object.
 */

#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <iostream>
#include <stdexcept>
#include <streambuf>
#include <string>

#include <boost/filesystem/path.hpp>

#include "cli/extract.hpp"
#include "release.hpp"
#include "setup/version.hpp"
#include "util/console.hpp"
#include "util/log.hpp"

namespace {

const char * const TAG = "innoextract";

enum Mode {
	ModeExtract = 0,
	ModeList = 1,
	ModeTest = 2,
	ModeInfo = 3,
};

enum ExitCode {
	ExitSuccess = 0,
	ExitUserError = 1,
	ExitDataError = 2,
	ExitCancelled = 3,
};

std::atomic<bool> g_cancel(false);

struct cancelled_error : public std::runtime_error {
	cancelled_error() : std::runtime_error("Cancelled by user") { }
};

/*! Holds the JNI state for the duration of one run (always on the calling thread). */
struct callback_target {
	JNIEnv * env;
	jobject callback;
	jmethodID on_line;
	jmethodID on_progress;
};

callback_target * g_target = NULL;

jstring new_utf8_string(JNIEnv * env, const std::string & str) {
	// NewStringUTF expects "modified UTF-8"; build the string from raw bytes via
	// java.lang.String(byte[], "UTF-8") so that arbitrary filenames survive.
	jbyteArray bytes = env->NewByteArray(jsize(str.size()));
	env->SetByteArrayRegion(bytes, 0, jsize(str.size()),
	                        reinterpret_cast<const jbyte *>(str.data()));
	jclass string_class = env->FindClass("java/lang/String");
	jmethodID ctor = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
	jstring charset = env->NewStringUTF("UTF-8");
	jstring result = static_cast<jstring>(env->NewObject(string_class, ctor, bytes, charset));
	env->DeleteLocalRef(charset);
	env->DeleteLocalRef(string_class);
	env->DeleteLocalRef(bytes);
	return result;
}

void emit_line(const std::string & line, bool is_error) {
	if(!g_target) {
		__android_log_print(is_error ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, TAG, "%s",
		                    line.c_str());
		return;
	}
	JNIEnv * env = g_target->env;
	jstring jline = new_utf8_string(env, line);
	env->CallVoidMethod(g_target->callback, g_target->on_line, jline, jboolean(is_error));
	env->DeleteLocalRef(jline);
	if(env->ExceptionCheck()) {
		env->ExceptionDescribe();
		env->ExceptionClear();
	}
}

/*! Stream buffer that splits output into lines and forwards each one to the callback. */
class line_streambuf : public std::streambuf {

	std::string buffer;
	bool is_error;

public:

	explicit line_streambuf(bool error) : is_error(error) { }

	void flush_line() {
		if(!buffer.empty()) {
			emit_line(buffer, is_error);
			buffer.clear();
		}
	}

protected:

	int_type overflow(int_type ch) override {
		if(traits_type::eq_int_type(ch, traits_type::eof())) {
			return traits_type::not_eof(ch);
		}
		char c = traits_type::to_char_type(ch);
		if(c == '\n') {
			flush_line();
		} else if(c != '\r') {
			buffer.push_back(c);
		}
		return ch;
	}

	std::streamsize xsputn(const char * s, std::streamsize n) override {
		for(std::streamsize i = 0; i < n; i++) {
			overflow(traits_type::to_int_type(s[i]));
		}
		return n;
	}

};

void on_progress(float value, const std::string & label) {
	if(g_cancel.load()) {
		throw cancelled_error();
	}
	if(!g_target) {
		return;
	}
	JNIEnv * env = g_target->env;
	jstring jlabel = new_utf8_string(env, label);
	env->CallVoidMethod(g_target->callback, g_target->on_progress, jfloat(value), jlabel);
	env->DeleteLocalRef(jlabel);
	if(env->ExceptionCheck()) {
		env->ExceptionDescribe();
		env->ExceptionClear();
	}
}

std::string to_std_string(JNIEnv * env, jstring str) {
	if(!str) {
		return std::string();
	}
	// Get the raw UTF-8 bytes via String.getBytes("UTF-8") (not modified UTF-8).
	jclass string_class = env->FindClass("java/lang/String");
	jmethodID get_bytes = env->GetMethodID(string_class, "getBytes", "(Ljava/lang/String;)[B");
	jstring charset = env->NewStringUTF("UTF-8");
	jbyteArray bytes = static_cast<jbyteArray>(env->CallObjectMethod(str, get_bytes, charset));
	std::string result;
	if(bytes) {
		jsize length = env->GetArrayLength(bytes);
		result.resize(size_t(length));
		if(length > 0) {
			env->GetByteArrayRegion(bytes, 0, length, reinterpret_cast<jbyte *>(&result[0]));
		}
		env->DeleteLocalRef(bytes);
	}
	env->DeleteLocalRef(charset);
	env->DeleteLocalRef(string_class);
	return result;
}

/*! Redirects std::cout / std::cerr and installs the progress hook for one run. */
struct output_redirect {

	line_streambuf out_buf;
	line_streambuf err_buf;
	std::streambuf * old_out;
	std::streambuf * old_err;

	output_redirect()
		: out_buf(false), err_buf(true)
		, old_out(std::cout.rdbuf(&out_buf))
		, old_err(std::cerr.rdbuf(&err_buf)) {
		progress_hook = &on_progress;
	}

	~output_redirect() {
		std::cout.flush();
		std::cerr.flush();
		out_buf.flush_line();
		err_buf.flush_line();
		std::cout.rdbuf(old_out);
		std::cerr.rdbuf(old_err);
		progress_hook = NULL;
	}

};

} // anonymous namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_onesixrom_innoextract_NativeLib_version(JNIEnv * env, jclass) {
	std::string version = std::string(innoextract_name) + " " + innoextract_version + "\n"
	                      + innosetup_versions;
	return new_utf8_string(env, version);
}

/*!
 * Release information generated from upstream's VERSION and LICENSE files:
 * { name, version, supported Inno Setup versions, copyright line, license text, bug tracker }
 */
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_onesixrom_innoextract_NativeLib_releaseInfoNative(JNIEnv * env, jclass) {
	const char * const fields[] = {
		innoextract_name, innoextract_version, innosetup_versions,
		innoextract_copyright, innoextract_license, innoextract_bugs,
	};
	const jsize count = jsize(sizeof(fields) / sizeof(*fields));
	jclass string_class = env->FindClass("java/lang/String");
	jobjectArray result = env->NewObjectArray(count, string_class, NULL);
	for(jsize i = 0; i < count; i++) {
		jstring value = new_utf8_string(env, fields[i]);
		env->SetObjectArrayElement(result, i, value);
		env->DeleteLocalRef(value);
	}
	env->DeleteLocalRef(string_class);
	return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_onesixrom_innoextract_NativeLib_cancel(JNIEnv *, jclass) {
	g_cancel.store(true);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_onesixrom_innoextract_NativeLib_run(JNIEnv * env, jclass,
                                           jstring jinstaller, jstring joutput_dir, jint mode,
                                           jboolean lowercase, jstring jlanguage,
                                           jstring jpassword, jboolean gog, jobject callback) {

	jclass callback_class = env->GetObjectClass(callback);
	callback_target target;
	target.env = env;
	target.callback = callback;
	target.on_line = env->GetMethodID(callback_class, "onLine", "(Ljava/lang/String;Z)V");
	target.on_progress = env->GetMethodID(callback_class, "onProgress", "(FLjava/lang/String;)V");
	env->DeleteLocalRef(callback_class);
	if(!target.on_line || !target.on_progress) {
		return ExitUserError;
	}

	const std::string installer = to_std_string(env, jinstaller);
	const std::string output_dir = to_std_string(env, joutput_dir);
	const std::string language = to_std_string(env, jlanguage);
	const std::string password = to_std_string(env, jpassword);

	g_cancel.store(false);
	g_target = &target;
	logger::total_errors = 0;
	logger::total_warnings = 0;

	int result = ExitSuccess;
	{
		output_redirect redirect;

		color::init(color::disable, color::enable);

		extract_options o;
		o.quiet = false;
		o.silent = false;
		logger::quiet = false;
		o.warn_unused = true;

		switch(mode) {
			case ModeList: o.list = true; o.list_sizes = true; break;
			case ModeTest: o.test = true; o.list = true; break;
			case ModeInfo: o.list_languages = true; o.gog_game_id = true; o.show_password = true; break;
			case ModeExtract:
			default: o.extract = true; o.list = true; break;
		}
		progress::set_enabled(o.extract || o.test);

		o.filenames.set_expand(true);
		o.filenames.set_lowercase(lowercase != JNI_FALSE);
		o.preserve_file_times = true;
		o.local_timestamps = false;
		o.codepage = 0;
		o.collisions = OverwriteCollisions;
		o.extract_temp = true;
		o.language = language;
		o.language_only = false;
		o.password = password;
		o.check_password = !password.empty();
		o.gog = (gog != JNI_FALSE);
		o.gog_galaxy = true;
		o.extract_unknown = true;
		o.output_dir = output_dir;

		try {
			process_file(installer, o);
		} catch(const cancelled_error & e) {
			std::cerr << e.what() << '\n';
			result = ExitCancelled;
		} catch(const std::ios_base::failure & e) {
			log_error << "Stream error while extracting files!\n"
			          << " └─ error reason: " << e.what();
		} catch(const format_error & e) {
			log_error << e.what();
		} catch(const std::runtime_error & e) {
			log_error << e.what();
		} catch(const setup::version_error &) {
			log_error << "Not a supported Inno Setup installer!";
		} catch(const std::exception & e) {
			log_error << "Unexpected error: " << e.what();
		} catch(...) {
			log_error << "Unexpected error";
		}

		if(result != ExitCancelled) {
			std::cout << "Done";
			if(logger::total_errors || logger::total_warnings) {
				std::cout << " with " << logger::total_errors << " error(s) and "
				          << logger::total_warnings << " warning(s)";
			}
			std::cout << '.' << std::endl;
			if(logger::total_errors) {
				result = ExitDataError;
			}
		}
	}

	g_target = NULL;
	return result;
}
