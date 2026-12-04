// SPDX-FileCopyrightText: 2026 RCSX2 contributors
// SPDX-License-Identifier: GPL-3.0+
//
// Saída de áudio do PCSX2 no Android via AAudio (M0.6). Segue o modelo do SDLAudioStream do core:
// subclasse de AudioStream que, no callback do sistema, chama ReadFrames() direto no buffer do
// AAudio (float, intercalado). O cubeb incluído no PCSX2 não tem backends Android e o áudio do
// SDL depende das classes Java do SDL, que o app não usa.

#include <aaudio/AAudio.h>

#include <algorithm>
#include <array>
#include <chrono>
#include <atomic>
#include <mutex>
#include <thread>

#include "common/Console.h"
#include "common/Error.h"

#include "pcsx2/PrecompiledHeader.h"
#include "pcsx2/Host/AudioStream.h"

namespace
{
	class AndroidAudioStream final : public AudioStream
	{
	public:
		AndroidAudioStream(u32 sample_rate, const AudioStreamParameters& parameters)
			: AudioStream(sample_rate, parameters)
		{
		}

		~AndroidAudioStream() override
		{
			{
				std::lock_guard<std::mutex> lock(m_mutex);
				m_destroying = true;
				CloseStreamLocked();  // AAudioStream_close espera o callback em andamento terminar
			}
			// Uma reabertura (fone desconectado) pode estar pendente: ela vê m_destroying e sai.
			while (m_restarting.load())
				std::this_thread::sleep_for(std::chrono::milliseconds(1));
		}

		bool Open(bool stretch_enabled, Error* error)
		{
			static constexpr std::array<SampleReader, static_cast<size_t>(AudioExpansionMode::Count)> sample_readers = {{
				// Disabled
				&StereoSampleReaderImpl,
				// StereoLFE
				&SampleReaderImpl<AudioExpansionMode::StereoLFE, READ_CHANNEL_FRONT_LEFT, READ_CHANNEL_FRONT_RIGHT,
					READ_CHANNEL_LFE>,
				// Quadraphonic
				&SampleReaderImpl<AudioExpansionMode::Quadraphonic, READ_CHANNEL_FRONT_LEFT, READ_CHANNEL_FRONT_RIGHT,
					READ_CHANNEL_REAR_LEFT, READ_CHANNEL_REAR_RIGHT>,
				// QuadraphonicLFE
				&SampleReaderImpl<AudioExpansionMode::QuadraphonicLFE, READ_CHANNEL_FRONT_LEFT, READ_CHANNEL_FRONT_RIGHT,
					READ_CHANNEL_LFE, READ_CHANNEL_REAR_LEFT, READ_CHANNEL_REAR_RIGHT>,
				// Surround51
				&SampleReaderImpl<AudioExpansionMode::Surround51, READ_CHANNEL_FRONT_LEFT, READ_CHANNEL_FRONT_RIGHT,
					READ_CHANNEL_FRONT_CENTER, READ_CHANNEL_LFE, READ_CHANNEL_REAR_LEFT, READ_CHANNEL_REAR_RIGHT>,
				// Surround71
				&SampleReaderImpl<AudioExpansionMode::Surround71, READ_CHANNEL_FRONT_LEFT, READ_CHANNEL_FRONT_RIGHT,
					READ_CHANNEL_FRONT_CENTER, READ_CHANNEL_LFE, READ_CHANNEL_SIDE_LEFT, READ_CHANNEL_SIDE_RIGHT,
					READ_CHANNEL_REAR_LEFT, READ_CHANNEL_REAR_RIGHT>,
			}};

			// O buffer intermediário precisa existir antes do primeiro callback.
			BaseInitialize(sample_readers[static_cast<size_t>(m_parameters.expansion_mode)], stretch_enabled);

			std::lock_guard<std::mutex> lock(m_mutex);
			return OpenStreamLocked(error);
		}

		void SetPaused(bool paused) override
		{
			std::lock_guard<std::mutex> lock(m_mutex);
			if (m_paused == paused)
				return;
			m_paused = paused;
			if (!m_stream)
				return;
			if (paused)
				AAudioStream_requestPause(m_stream);
			else
				AAudioStream_requestStart(m_stream);
		}

	private:
		bool OpenStreamLocked(Error* error)
		{
			AAudioStreamBuilder* builder = nullptr;
			aaudio_result_t res = AAudio_createStreamBuilder(&builder);
			if (res != AAUDIO_OK)
			{
				Error::SetStringFmt(error, "AAudio_createStreamBuilder: {}", AAudio_convertResultToText(res));
				return false;
			}

			const u32 latency_ms = m_parameters.minimal_output_latency ? m_parameters.buffer_ms : m_parameters.output_latency_ms;
			AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
			AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(m_sample_rate));
			AAudioStreamBuilder_setChannelCount(builder, m_output_channels);
			AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
			AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
			AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
			AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_GAME);
			AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
			AAudioStreamBuilder_setDataCallback(builder, &DataCallback, this);
			AAudioStreamBuilder_setErrorCallback(builder, &ErrorCallback, this);
			res = AAudioStreamBuilder_openStream(builder, &m_stream);
			AAudioStreamBuilder_delete(builder);
			if (res != AAUDIO_OK)
			{
				m_stream = nullptr;
				Error::SetStringFmt(error, "AAudioStreamBuilder_openStream: {}", AAudio_convertResultToText(res));
				return false;
			}

			// Buffer de hardware perto da latência pedida (em múltiplos do burst do dispositivo).
			const int32_t burst = std::max(AAudioStream_getFramesPerBurst(m_stream), 1);
			const int32_t wanted = static_cast<int32_t>(GetBufferSizeForMS(m_sample_rate, latency_ms));
			AAudioStream_setBufferSizeInFrames(m_stream, std::max(burst * 2, (wanted / burst) * burst));

			INFO_LOG("AAudio: {} Hz, {} canais, burst {} frames, buffer {} frames ({} ms pedidos)",
				AAudioStream_getSampleRate(m_stream), AAudioStream_getChannelCount(m_stream), burst,
				AAudioStream_getBufferSizeInFrames(m_stream), latency_ms);

			m_last_xruns = 0;
			if (!m_paused)
				AAudioStream_requestStart(m_stream);
			return true;
		}

		void CloseStreamLocked()
		{
			if (!m_stream)
				return;
			INFO_LOG("AAudio: fechando; {} underruns, buffer final {} frames ({} ms)", AAudioStream_getXRunCount(m_stream),
				AAudioStream_getBufferSizeInFrames(m_stream),
				GetMSForBufferSize(m_sample_rate, static_cast<u32>(AAudioStream_getBufferSizeInFrames(m_stream))));
			AAudioStream_requestStop(m_stream);
			AAudioStream_close(m_stream);
			m_stream = nullptr;
		}

		static aaudio_data_callback_result_t DataCallback(AAudioStream* stream, void* user, void* audio_data, int32_t num_frames)
		{
			auto* self = static_cast<AndroidAudioStream*>(user);
			self->TuneLatency(stream);
			self->ReadFrames(static_cast<SampleType*>(audio_data), static_cast<u32>(num_frames));
			return AAUDIO_CALLBACK_RESULT_CONTINUE;
		}

		// Ajuste adaptativo (técnica do LatencyTuner do Oboe): a cada underrun novo, o buffer de
		// hardware cresce um burst, até ~100 ms. Latência baixa onde dá, folga só onde precisa.
		// Sem log aqui (thread de tempo real); o resumo sai ao fechar a stream.
		void TuneLatency(AAudioStream* stream)
		{
			const int32_t xruns = AAudioStream_getXRunCount(stream);
			if (xruns <= m_last_xruns)
				return;
			m_last_xruns = xruns;
			const int32_t burst = std::max(AAudioStream_getFramesPerBurst(stream), 1);
			const int32_t cap = std::min(AAudioStream_getBufferCapacityInFrames(stream),
				static_cast<int32_t>(GetBufferSizeForMS(m_sample_rate, 100)));
			const int32_t size = AAudioStream_getBufferSizeInFrames(stream);
			if (size + burst <= cap)
				AAudioStream_setBufferSizeInFrames(stream, size + burst);
		}

		// Ex.: fone desconectado. O AAudio proíbe fechar/reabrir a stream dentro do callback.
		static void ErrorCallback(AAudioStream*, void* user, aaudio_result_t error)
		{
			if (error != AAUDIO_ERROR_DISCONNECTED)
				return;
			auto* self = static_cast<AndroidAudioStream*>(user);
			if (self->m_restarting.exchange(true))
				return;
			std::thread([self]() {
				std::lock_guard<std::mutex> lock(self->m_mutex);
				if (!self->m_destroying)
				{
					WARNING_LOG("AAudio: dispositivo desconectado, reabrindo a saída de áudio.");
					self->CloseStreamLocked();
					Error err;
					if (!self->OpenStreamLocked(&err))
						ERROR_LOG("AAudio: falha ao reabrir: {}", err.GetDescription());
				}
				self->m_restarting = false;
			}).detach();
		}

		std::mutex m_mutex;
		AAudioStream* m_stream = nullptr;
		bool m_destroying = false;
		std::atomic<bool> m_restarting{false};
		int32_t m_last_xruns = 0;  // só tocado na thread de áudio (e zerado ao abrir)
	};
} // namespace

std::unique_ptr<AudioStream> Host::CreateAndroidAudioStream(u32 sample_rate, const AudioStreamParameters& parameters,
	bool stretch_enabled, Error* error)
{
	auto stream = std::make_unique<AndroidAudioStream>(sample_rate, parameters);
	if (!stream->Open(stretch_enabled, error))
		return {};
	return stream;
}
