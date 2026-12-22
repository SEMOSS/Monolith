/*******************************************************************************
 * Copyright 2015 Defense Health Agency (DHA)
 *
 * If your use of this software does not include any GPLv2 components:
 * 	Licensed under the Apache License, Version 2.0 (the "License");
 * 	you may not use this file except in compliance with the License.
 * 	You may obtain a copy of the License at
 *
 * 	  http://www.apache.org/licenses/LICENSE-2.0
 *
 * 	Unless required by applicable law or agreed to in writing, software
 * 	distributed under the License is distributed on an "AS IS" BASIS,
 * 	WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * 	See the License for the specific language governing permissions and
 * 	limitations under the License.
 * ----------------------------------------------------------------------------
 * If your use of this software includes any GPLv2 components:
 * 	This program is free software; you can redistribute it and/or
 * 	modify it under the terms of the GNU General Public License
 * 	as published by the Free Software Foundation; either version 2
 * 	of the License, or (at your option) any later version.
 *
 * 	This program is distributed in the hope that it will be useful,
 * 	but WITHOUT ANY WARRANTY; without even the implied warranty of
 * 	MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * 	GNU General Public License for more details.
 *******************************************************************************/
package prerna.web.services.util;

import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.OutputStream;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.openrdf.query.QueryEvaluationException;
import org.openrdf.query.TupleQueryResult;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.StreamingOutput;

public class TupleStreamingOutput implements StreamingOutput {

	private static final Logger classLogger = LogManager.getLogger(TupleStreamingOutput.class);

	TupleQueryResult gqr = null;

	public TupleStreamingOutput(TupleQueryResult gqr) {
		this.gqr = gqr;
	}

	/**
	 * Writes each row of the query result as a serialized object, then the string
	 * "null" to mark the end, and closes the query result. A failed query ends the
	 * stream without the marker.
	 *
	 * @param outputStream the response stream
	 * @throws IOException when the response stream cannot be written
	 */
	@Override
	public void write(OutputStream outputStream) throws IOException, WebApplicationException {
		ObjectOutputStream os = new ObjectOutputStream(outputStream);
		try {
			while (gqr.hasNext()) {
				os.writeObject(gqr.next());
			}
			os.writeObject("null");
		} catch (QueryEvaluationException e) {
			classLogger.error("Failed to evaluate the tuple query result and write the objects to the output stream",
					e);
		} finally {
			os.flush();
			try {
				gqr.close();
			} catch (QueryEvaluationException e) {
				classLogger.error("Failed to close the tuple query result", e);
			}
		}
	}
}
